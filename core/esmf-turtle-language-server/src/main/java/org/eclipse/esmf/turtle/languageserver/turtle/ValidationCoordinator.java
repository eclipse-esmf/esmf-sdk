/*
 * Copyright (c) 2026 Robert Bosch Manufacturing Solutions GmbH
 *
 * See the AUTHORS file(s) distributed with this work for additional
 * information regarding authorship.
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * SPDX-License-Identifier: MPL-2.0
 */

package org.eclipse.esmf.turtle.languageserver.turtle;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;

import org.eclipse.esmf.aspectmodel.ViolationReport;
import org.eclipse.esmf.aspectmodel.resolver.github.DocumentUriResolver;
import org.eclipse.esmf.aspectmodel.validation.ProcessingViolationBuilder;
import org.eclipse.esmf.turtle.languageserver.lsp.WorkDoneProgress;
import org.eclipse.esmf.turtle.languageserver.lsp.diagnostic.ViolationProvider;
import org.eclipse.esmf.turtle.languageserver.lsp.text.Document;
import org.eclipse.esmf.turtle.languageserver.lsp.text.ParsedDocument;
import org.eclipse.esmf.turtle.languageserver.lsp.text.TreeSitterTurtleParserService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ValidationCoordinator extends TurtleService implements AutoCloseable {
   private static final Logger LOG = LoggerFactory.getLogger( ValidationCoordinator.class );
   private static final long IDLE_VALIDATION_DELAY_SECONDS = 2L;

   private final List<ViolationProvider> violationProviders;
   private final BiConsumer<Document, ViolationReport> onValidationComplete;
   private final ExecutorService executorService;
   private final ScheduledExecutorService scheduler;
   private final Object fallbackParserLock = new Object();
   private final TreeSitterTurtleParserService parserService;
   private final WorkDoneProgress progress;
   private final AtomicBoolean closed = new AtomicBoolean();
   private final Map<Document, DocumentState> documentStates = new ConcurrentHashMap<>();

   public ValidationCoordinator(
         final List<ViolationProvider> violationProviders,
         final BiConsumer<Document, ViolationReport> onValidationComplete ) {
      this( violationProviders, onValidationComplete, null, new WorkDoneProgress() );
   }

   public ValidationCoordinator(
         final List<ViolationProvider> violationProviders,
         final BiConsumer<Document, ViolationReport> onValidationComplete,
         final TreeSitterTurtleParserService parserService,
         final WorkDoneProgress progress ) {
      this.violationProviders = violationProviders;
      this.onValidationComplete = onValidationComplete;
      this.parserService = parserService;
      this.progress = progress;
      executorService = Executors.newSingleThreadExecutor( Thread.ofPlatform().name( "semantic-models-validation-", 0 ).factory() );
      scheduler = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name( "semantic-models-validation-debounce-", 0 ).factory() );
   }

   public void beginPendingValidation( final Document document ) {
      if ( document == null || closed.get() || isExemptFromValidation( document ) ) {
         return;
      }
      final DocumentState state = stateFor( document );
      synchronized ( state ) {
         if ( state.closed ) {
            return;
         }
         state.pendingCount++;
      }
      scheduleProgressBegin( document, state );
   }

   public void finishPendingValidation( final Document document ) {
      if ( document == null ) {
         return;
      }
      final DocumentState state = documentStates.get( document );
      if ( state == null ) {
         return;
      }
      final boolean shouldEndProgress;
      synchronized ( state ) {
         if ( state.pendingCount > 0 ) {
            state.pendingCount--;
         }
         shouldEndProgress = !state.isActive();
      }
      if ( shouldEndProgress ) {
         state.endProgress( null );
      }
   }

   public void onDocumentOpened( final ParsedDocument parsedDocument ) {
      if ( closed.get() ) {
         return;
      }
      final Document document = parsedDocument.sourceDocument();
      stateFor( document ).cancelRunning( document );
      validateFast( parsedDocument );
      validateAsync( parsedDocument );
   }

   public void onDocumentChanged( final ParsedDocument parsedDocument ) {
      validateFastAndReschedule( parsedDocument );
   }

   public void onDocumentSaved( final ParsedDocument parsedDocument ) {
      validateFastAndReschedule( parsedDocument );
   }

   public void onDocumentClosed( final Document document ) {
      if ( document == null ) {
         return;
      }
      final DocumentState state = documentStates.remove( document );
      if ( state != null ) {
         state.close( document );
      }
   }

   @Override
   public void close() {
      if ( !closed.compareAndSet( false, true ) ) {
         return;
      }
      documentStates.forEach( ( document, state ) -> state.close( document ) );
      documentStates.clear();
      scheduler.shutdownNow();
      executorService.shutdownNow();
      scheduler.close();
      executorService.close();
   }

   public CompletableFuture<ViolationReport> validateAsync( final ParsedDocument parsedDocument ) {
      if ( closed.get() ) {
         return CompletableFuture.completedFuture( ViolationReport.EMPTY );
      }
      final Document document = parsedDocument.sourceDocument();
      final DocumentState state = stateFor( document );
      final long generation;
      final CompletableFuture<ViolationReport> future;
      synchronized ( state ) {
         if ( state.closed ) {
            return CompletableFuture.completedFuture( ViolationReport.EMPTY );
         }
         state.cancelRunning( document );
         generation = ++state.generation;
         try {
            future = CompletableFuture.supplyAsync( () -> validateDelayed( parsedDocument, state ), executorService );
         } catch ( final RejectedExecutionException exception ) {
            return CompletableFuture.completedFuture( ViolationReport.EMPTY );
         }
         state.runningTask = future;
      }
      scheduleProgressBegin( document, state );
      future.whenComplete( ( result, throwable ) -> completeAsyncValidation( document, state, future, generation, result, throwable ) );
      return future;
   }

   private void validateFastAndReschedule( final ParsedDocument parsedDocument ) {
      if ( closed.get() ) {
         return;
      }
      final Document document = parsedDocument.sourceDocument();
      final DocumentState state = stateFor( document );
      state.cancelRunning( document );
      onValidationComplete.accept( document, validateFast( parsedDocument ) );
      rescheduleValidation( parsedDocument, state );
   }

   private void rescheduleValidation( final ParsedDocument parsedDocument, final DocumentState state ) {
      final Document document = parsedDocument.sourceDocument();
      synchronized ( state ) {
         if ( closed.get() || state.closed ) {
            return;
         }
         state.cancelScheduled();
         final ScheduledFuture<?>[] taskRef = new ScheduledFuture<?>[1];
         try {
            taskRef[0] = scheduler.schedule(
                  () -> {
                     synchronized ( state ) {
                        if ( state.closed || state.scheduledTask != taskRef[0] ) {
                           return;
                        }
                        state.scheduledTask = null;
                     }
                     LOG.debug( "[debounce] idle timeout reached, submitting document validation for URI={}", document.uri() );
                     validateAsync( parsedDocument );
                  },
                  IDLE_VALIDATION_DELAY_SECONDS,
                  TimeUnit.SECONDS
            );
         } catch ( final RejectedExecutionException exception ) {
            return;
         }
         state.scheduledTask = taskRef[0];
      }
      scheduleProgressBegin( document, state );
   }

   private void completeAsyncValidation( final Document document, final DocumentState state,
         final CompletableFuture<ViolationReport> future, final long generation,
         final ViolationReport result, final Throwable throwable ) {
      final boolean shouldEndProgress;
      final long currentGeneration;
      final boolean isClosed;
      synchronized ( state ) {
         if ( state.runningTask == future ) {
            state.runningTask = null;
         }
         shouldEndProgress = !state.isActive();
         currentGeneration = state.generation;
         isClosed = state.closed;
      }
      if ( shouldEndProgress ) {
         state.endProgress( "Model validation complete" );
      }
      final Throwable failure = unwrap( throwable );
      if ( failure instanceof CancellationException || future.isCancelled() ) {
         LOG.debug( "[cancel] document validation cancelled for URI={}", document.uri() );
         return;
      }
      if ( isClosed || generation != currentGeneration ) {
         LOG.debug( "[stale] ignoring stale result for URI={}, generation={}, current={}", document.uri(), generation,
               isClosed ? 0L : currentGeneration );
         return;
      }
      if ( failure != null ) {
         LOG.error( "[error] document validation failed for URI={}", document.uri(), failure );
         return;
      }
      onValidationComplete.accept( document, result );
   }

   private void scheduleProgressBegin( final Document document, final DocumentState state ) {
      if ( closed.get() || isExemptFromValidation( document ) || state.hasProgress() ) {
         return;
      }
      try {
         scheduler.execute( () -> beginProgress( document, state, true ) );
      } catch ( final RejectedExecutionException ignored ) {
         // Coordinator was closed concurrently
      }
   }

   private void beginProgress( final Document document, final DocumentState state, final boolean requireActive ) {
      synchronized ( state.progressLock ) {
         if ( closed.get() || isExemptFromValidation( document ) || !state.canBeginProgress( requireActive ) ) {
            return;
         }
         final WorkDoneProgress.Task task = progress.begin( progressTitle( document ) );
         if ( !state.attachProgress( task, closed.get(), requireActive ) ) {
            task.end( null );
         }
      }
   }

   private DocumentState stateFor( final Document document ) {
      return documentStates.computeIfAbsent( document, ignored -> new DocumentState() );
   }

   private ViolationReport executeViolationProvider( final ViolationProvider provider, final ParsedDocument parsedDocument ) {
      try {
         return provider.validate( parsedDocument );
      } catch ( final Throwable throwable ) {
         LOG.error( "[error] unexpected runtime failure during validation for URI={}",
               parsedDocument.sourceDocument().uri(), throwable );
         return new ViolationReport( ProcessingViolationBuilder.builder()
               .message( throwable.getMessage() )
               .cause( Optional.of( throwable ) )
               .build() );
      }
   }

   private ViolationReport validateDelayed( final ParsedDocument parsedDocument, final DocumentState state ) {
      if ( isExemptFromValidation( parsedDocument ) ) {
         return ViolationReport.EMPTY;
      }
      beginProgress( parsedDocument.sourceDocument(), state, false );
      return validate( parsedDocument, ViolationProvider.Type.DELAYED );
   }

   private static String progressTitle( final Document document ) {
      return DocumentUriResolver.localFilePath( document.uri() )
            .map( filePath -> "Validating %s in %s".formatted( filePath.getFileName(), filePath.getParent() ) )
            .orElseGet( () -> "Validating %s".formatted( document.uri() ) );
   }

   private ViolationReport validateFast( final ParsedDocument parsedDocument ) {
      return validate( parsedDocument, ViolationProvider.Type.FAST );
   }

   private ViolationReport validate( final ParsedDocument parsedDocument, final ViolationProvider.Type type ) {
      if ( isExemptFromValidation( parsedDocument ) ) {
         return ViolationReport.EMPTY;
      }
      if ( parserService != null ) {
         return parserService.withExistingParsedDocument( parsedDocument.sourceDocument(),
                     document -> validateForCurrentDocument( document, type ) )
               .orElse( ViolationReport.EMPTY );
      }
      synchronized ( fallbackParserLock ) {
         return validateForCurrentDocument( parsedDocument, type );
      }
   }

   private ViolationReport validateForCurrentDocument( final ParsedDocument parsedDocument, final ViolationProvider.Type type ) {
      final ViolationReport result = violationProviders.stream()
            .filter( provider -> provider.type().equals( type ) )
            .map( provider -> executeViolationProvider( provider, parsedDocument ) )
            .reduce( ViolationReport::merge )
            .orElse( ViolationReport.EMPTY );
      final DocumentState state = documentStates.get( parsedDocument.sourceDocument() );
      return state == null ? result : state.updateAndMergeResult( type, result );
   }

   private static Throwable unwrap( final Throwable throwable ) {
      if ( throwable instanceof CompletionException && throwable.getCause() != null ) {
         return throwable.getCause();
      }
      return throwable;
   }

   private static final class DocumentState {
      private final Object progressLock = new Object();
      private int pendingCount;
      private long generation;
      private ScheduledFuture<?> scheduledTask;
      private CompletableFuture<ViolationReport> runningTask;
      private WorkDoneProgress.Task progressTask;
      private ViolationReport fastResult = ViolationReport.EMPTY;
      private ViolationReport delayedResult = ViolationReport.EMPTY;
      private boolean closed;

      synchronized boolean isActive() {
         return pendingCount > 0 || scheduledTask != null || runningTask != null;
      }

      synchronized boolean hasProgress() {
         return progressTask != null;
      }

      synchronized boolean canBeginProgress( final boolean requireActive ) {
         return !closed && progressTask == null && ( !requireActive || isActive() );
      }

      synchronized boolean attachProgress( final WorkDoneProgress.Task task, final boolean coordinatorClosed,
            final boolean requireActive ) {
         if ( coordinatorClosed || closed || progressTask != null || ( requireActive && !isActive() ) ) {
            return false;
         }
         progressTask = task;
         return true;
      }

      void endProgress( final String message ) {
         final WorkDoneProgress.Task task;
         synchronized ( this ) {
            task = progressTask;
            progressTask = null;
         }
         if ( task != null ) {
            task.end( message );
         }
      }

      synchronized void cancelScheduled() {
         if ( scheduledTask != null ) {
            scheduledTask.cancel( false );
            scheduledTask = null;
         }
      }

      synchronized void cancelRunning( final Document document ) {
         if ( runningTask != null ) {
            LOG.debug( "[cancel] cancelling in-flight document validation for URI={}", document.uri() );
            runningTask.cancel( true );
            runningTask = null;
         }
      }

      synchronized ViolationReport updateAndMergeResult( final ViolationProvider.Type type, final ViolationReport result ) {
         if ( type == ViolationProvider.Type.FAST ) {
            fastResult = result;
            return result.merge( delayedResult );
         }
         delayedResult = result;
         return result.merge( fastResult );
      }

      void close( final Document document ) {
         final WorkDoneProgress.Task task;
         synchronized ( this ) {
            closed = true;
            pendingCount = 0;
            cancelScheduled();
            cancelRunning( document );
            task = progressTask;
            progressTask = null;
         }
         if ( task != null ) {
            task.end( null );
         }
      }
   }
}

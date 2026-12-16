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

package org.eclipse.esmf.turtle.languageserver.lsp.text;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import org.eclipse.esmf.aspectmodel.ViolationReport;
import org.eclipse.esmf.turtle.languageserver.turtle.index.ExternalIndexService;
import org.eclipse.esmf.turtle.languageserver.turtle.index.WorkspaceIndexService;
import org.eclipse.esmf.turtle.languageserver.aspect.navigation.AspectNavigationService;
import org.eclipse.esmf.turtle.languageserver.graphical.GraphicalViewService;
import org.eclipse.esmf.turtle.languageserver.graphical.protocol.GraphicalViewRenderParams;
import org.eclipse.esmf.turtle.languageserver.graphical.protocol.GraphicalViewRenderResult;
import org.eclipse.esmf.turtle.languageserver.graphical.protocol.GraphicalViewResolveAttributeTargetParams;
import org.eclipse.esmf.turtle.languageserver.graphical.protocol.GraphicalViewResolveAttributeTargetResult;
import org.eclipse.esmf.turtle.languageserver.graphical.protocol.GraphicalViewResolveTargetParams;
import org.eclipse.esmf.turtle.languageserver.graphical.protocol.GraphicalViewResolveTargetResult;
import org.eclipse.esmf.turtle.languageserver.lsp.ResolutionStrategyService;
import org.eclipse.esmf.turtle.languageserver.lsp.WorkDoneProgress;
import org.eclipse.esmf.turtle.languageserver.lsp.diagnostic.DiagnosticMapper;
import org.eclipse.esmf.turtle.languageserver.lsp.diagnostic.ResolutionStrategyAwareViolationProvider;
import org.eclipse.esmf.turtle.languageserver.lsp.diagnostic.ViolationProvider;
import org.eclipse.esmf.turtle.languageserver.structure.DocumentSymbolService;
import org.eclipse.esmf.turtle.languageserver.structure.TurtleTokenService;
import org.eclipse.esmf.turtle.languageserver.turtle.TurtleCompletionService;
import org.eclipse.esmf.turtle.languageserver.turtle.TurtleInlineCompletionService;
import org.eclipse.esmf.turtle.languageserver.turtle.ValidationCoordinator;

import com.google.common.collect.Streams;
import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionItemCapabilities;
import org.eclipse.lsp4j.CompletionList;
import org.eclipse.lsp4j.CompletionParams;
import org.eclipse.lsp4j.DefinitionParams;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DidSaveTextDocumentParams;
import org.eclipse.lsp4j.DocumentSymbol;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.InlineCompletionItem;
import org.eclipse.lsp4j.InlineCompletionList;
import org.eclipse.lsp4j.InlineCompletionParams;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.LocationLink;
import org.eclipse.lsp4j.ReferenceParams;
import org.eclipse.lsp4j.SemanticTokens;
import org.eclipse.lsp4j.SemanticTokensParams;
import org.eclipse.lsp4j.SymbolInformation;
import org.eclipse.lsp4j.TextDocumentContentChangeEvent;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.TextDocumentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class TurtleTextDocumentService implements TextDocumentService {
   private static final Logger LOG = LoggerFactory.getLogger( TurtleTextDocumentService.class );

   private final TextDocumentClientNotifier clientNotifier;
   private final AspectNavigationService aspectNavigationService;
   private final WorkspaceIndexService workspaceIndexService;
   private final TurtleCompletionService turtleCompletionService;
   private final TurtleInlineCompletionService turtleInlineCompletionService;
   private final ValidationCoordinator validationCoordinator;
   private final TreeSitterTurtleParserService turtleParserService;
   private final TurtleTokenService tokenService;
   private final DocumentSymbolService documentSymbolService;
   private final GraphicalViewService graphicalViewService;
   private final Map<String, Document> documents = new ConcurrentHashMap<>();
   private final ExecutorService documentEventExecutor = Executors.newSingleThreadExecutor(
         Thread.ofPlatform().name( "semantic-models-document-events-", 0 ).factory() );
   private final ExecutorService asyncExecutor = Executors.newCachedThreadPool(
         r -> {
            final Thread t = new Thread( r, "semantic-models-async-worker" );
            t.setDaemon( true );
            return t;
         } );
   private final AtomicBoolean closed = new AtomicBoolean();
   private volatile boolean snippetSupport;

   public TurtleTextDocumentService( final ResolutionStrategyService resolutionStrategyService,
         final WorkspaceIndexService workspaceIndexService, final ExternalIndexService externalIndexService,
         final WorkDoneProgress workDoneProgress ) {
      this.workspaceIndexService = workspaceIndexService;
      clientNotifier = new TextDocumentClientNotifier( new DiagnosticMapper() );
      turtleCompletionService = new TurtleCompletionService();
      turtleInlineCompletionService = new TurtleInlineCompletionService();
      turtleParserService = new TreeSitterTurtleParserService();
      tokenService = new TurtleTokenService();
      aspectNavigationService = new AspectNavigationService( workspaceIndexService, externalIndexService );
      graphicalViewService = new GraphicalViewService( documents, turtleParserService, resolutionStrategyService );
      documentSymbolService = new DocumentSymbolService( turtleParserService );
      final List<ViolationProvider> violationProviders =
            Streams.stream( ServiceLoader.load( ViolationProvider.class ).iterator() ).toList();
      violationProviders.forEach( provider -> {
         if ( provider instanceof final ResolutionStrategyAwareViolationProvider aware ) {
            aware.setResolutionStrategyService( resolutionStrategyService );
         }
      } );
      validationCoordinator = new ValidationCoordinator( violationProviders, clientNotifier::publishDiagnostics, turtleParserService,
            workDoneProgress );
   }

   public void connect( final LanguageClient client ) {
      clientNotifier.connect( client );
   }

   public void shutdown() {
      if ( !closed.compareAndSet( false, true ) ) {
         return;
      }
      documentEventExecutor.shutdownNow();
      asyncExecutor.shutdownNow();
      validationCoordinator.close();
      graphicalViewService.close();
      try {
         if ( !documentEventExecutor.awaitTermination( 5, TimeUnit.SECONDS ) ) {
            LOG.warn( "[server] timed out waiting for document event worker to stop" );
         }
         if ( !asyncExecutor.awaitTermination( 5, TimeUnit.SECONDS ) ) {
            LOG.warn( "[server] timed out waiting for request workers to stop" );
         }
      } catch ( final InterruptedException exception ) {
         Thread.currentThread().interrupt();
      }
      documents.clear();
      turtleParserService.close();
   }

   public CompletableFuture<GraphicalViewRenderResult> renderGraphicalView( final GraphicalViewRenderParams params ) {
      return graphicalViewService.render( params );
   }

   public CompletableFuture<GraphicalViewResolveTargetResult> resolveGraphicalViewTarget( final GraphicalViewResolveTargetParams params ) {
      return graphicalViewService.resolveTarget( params );
   }

   public CompletableFuture<GraphicalViewResolveAttributeTargetResult> resolveGraphicalViewAttributeTarget(
         final GraphicalViewResolveAttributeTargetParams params ) {
      return graphicalViewService.resolveAttributeTarget( params );
   }

   public CompletableFuture<ViolationReport> validateDocument( final String uri ) {
      final Document document = documents.get( uri );
      if ( document == null || closed.get() ) {
         return CompletableFuture.completedFuture( ViolationReport.EMPTY );
      }
      validationCoordinator.beginPendingValidation( document );
      try {
         return CompletableFuture.supplyAsync( () -> {
            try {
               final ParsedDocument parsedDocument = turtleParserService.apply( document );
               return validationCoordinator.validateAsync( parsedDocument );
            } finally {
               validationCoordinator.finishPendingValidation( document );
            }
         }, documentEventExecutor ).thenCompose( Function.identity() );
      } catch ( final RejectedExecutionException exception ) {
         validationCoordinator.finishPendingValidation( document );
         return CompletableFuture.completedFuture( ViolationReport.EMPTY );
      }
   }

   public void initialize( final InitializeParams params ) {
      snippetSupport = supportsSnippets( params );
   }

   @Override
   public void didOpen( final DidOpenTextDocumentParams params ) {
      final String uri = params.getTextDocument().getUri();
      final String content = params.getTextDocument().getText();
      LOG.debug( "[lsp] didOpen uri={} contentLength={}", uri, content.length() );
      final Document document = new Document( URI.create( uri ), content );
      documents.put( uri, document );
      validationCoordinator.beginPendingValidation( document );
      submitDocumentEvent( () -> {
         try {
            if ( closed.get() || documents.get( uri ) != document ) {
               return;
            }
            turtleParserService.onOpen( document );
            final ParsedDocument parsedDocument = turtleParserService.apply( document );
            if ( closed.get() || documents.get( uri ) != document ) {
               return;
            }
            workspaceIndexService.update( parsedDocument );
            validationCoordinator.onDocumentOpened( parsedDocument );
         } finally {
            validationCoordinator.finishPendingValidation( document );
         }
      }, () -> validationCoordinator.finishPendingValidation( document ) );
   }

   @Override
   public void didChange( final DidChangeTextDocumentParams params ) {
      final String uri = params.getTextDocument().getUri();
      final Document document = documents.get( uri );
      if ( document == null ) {
         LOG.warn( "[lsp] didChange unknown document uri={}", uri );
         return;
      }
      final List<TextDocumentContentChangeEvent> changes = List.copyOf( params.getContentChanges() );
      LOG.debug( "[lsp] didChange uri={} changes={}", uri, changes.size() );
      validationCoordinator.beginPendingValidation( document );
      submitDocumentEvent( () -> {
         try {
            if ( closed.get() || documents.get( uri ) != document ) {
               return;
            }
            for ( final TextDocumentContentChangeEvent change : changes ) {
               document.update( change.getRange(), change.getText() );
               turtleParserService.onChange( document, change );
            }
            final ParsedDocument parsedDocument = turtleParserService.apply( document );
            if ( closed.get() || documents.get( uri ) != document ) {
               return;
            }
            workspaceIndexService.update( parsedDocument );
            validationCoordinator.onDocumentChanged( parsedDocument );
         } finally {
            validationCoordinator.finishPendingValidation( document );
         }
      }, () -> validationCoordinator.finishPendingValidation( document ) );
   }

   @Override
   public void didClose( final DidCloseTextDocumentParams params ) {
      final String uri = params.getTextDocument().getUri();
      LOG.debug( "[lsp] didClose uri={}", uri );
      final Document document = documents.remove( uri );
      submitDocumentEvent( () -> {
         if ( document != null ) {
            validationCoordinator.onDocumentClosed( document );
            turtleParserService.remove( document );
            workspaceIndexService.didClose( document.uri() );
         }
         clientNotifier.publishEmptyDiagnostics( uri );
      }, () -> {} );
   }

   @Override
   public void didSave( final DidSaveTextDocumentParams params ) {
      final String uri = params.getTextDocument().getUri();
      final Document document = documents.get( uri );
      LOG.debug( "[lsp] didSave uri={}", uri );
      if ( document == null ) {
         LOG.warn( "[lsp] didSave unknown document uri={}", uri );
         return;
      }
      validationCoordinator.beginPendingValidation( document );
      submitDocumentEvent( () -> {
         try {
            if ( closed.get() || documents.get( uri ) != document ) {
               return;
            }
            document.rope().rebalance();
            turtleParserService.onOpen( document );
            final ParsedDocument parsedDocument = turtleParserService.apply( document );
            if ( closed.get() || documents.get( uri ) != document ) {
               return;
            }
            validationCoordinator.onDocumentSaved( parsedDocument );
         } finally {
            validationCoordinator.finishPendingValidation( document );
         }
      }, () -> validationCoordinator.finishPendingValidation( document ) );
   }

   private void submitDocumentEvent( final Runnable task, final Runnable onRejected ) {
      if ( closed.get() ) {
         onRejected.run();
         return;
      }
      try {
         documentEventExecutor.execute( task );
      } catch ( final RejectedExecutionException exception ) {
         onRejected.run();
      }
   }

   @Override
   public CompletableFuture<SemanticTokens> semanticTokensFull( final SemanticTokensParams params ) {
      final String uri = params.getTextDocument().getUri();
      final Document document = documents.get( uri );
      LOG.debug( "[lsp] semanticTokensFull uri={}", uri );
      if ( document == null ) {
         return CompletableFuture.completedFuture( new SemanticTokens( List.of() ) );
      }
      return CompletableFuture.supplyAsync(
            () -> turtleParserService.withParsedDocument( document, tokenService::buildSemanticTokens ), asyncExecutor );
   }

   @Override
   public CompletableFuture<Either<List<? extends Location>, List<? extends LocationLink>>> definition( final DefinitionParams params ) {
      final URI uri = URI.create( params.getTextDocument().getUri() );
      return CompletableFuture.supplyAsync(
            () -> Either.forLeft( aspectNavigationService.findDefinitions( uri, params.getPosition() ) ), asyncExecutor );
   }

   @Override
   public CompletableFuture<List<? extends Location>> references( final ReferenceParams params ) {
      final URI uri = URI.create( params.getTextDocument().getUri() );
      final boolean includeDeclaration = params.getContext() != null && params.getContext().isIncludeDeclaration();
      return CompletableFuture.supplyAsync(
            () -> aspectNavigationService.findReferences( uri, params.getPosition(), includeDeclaration ), asyncExecutor );
   }

   @Override
   public CompletableFuture<List<Either<SymbolInformation, DocumentSymbol>>> documentSymbol( final DocumentSymbolParams params ) {
      final String uri = params.getTextDocument().getUri();
      final Document document = documents.get( uri );
      LOG.debug( "[lsp] documentSymbol uri={}", uri );
      if ( document == null ) {
         return CompletableFuture.completedFuture( List.of() );
      }
      return CompletableFuture.supplyAsync( () -> turtleParserService.withParsedDocument( document,
            parsedDocument -> documentSymbolService.symbols( parsedDocument ).stream()
                  .map( Either::<SymbolInformation, DocumentSymbol>forRight ).toList() ),
            asyncExecutor );
   }

   @Override
   public CompletableFuture<Either<List<CompletionItem>, CompletionList>> completion( final CompletionParams position ) {
      final String uri = position.getTextDocument().getUri();
      final Document document = documents.get( uri );
      if ( document == null ) {
         return CompletableFuture.completedFuture( Either.forLeft( List.of() ) );
      }
      return CompletableFuture.supplyAsync( () -> turtleParserService.withParsedDocument( document,
            parsedDocument -> Either.forLeft( turtleCompletionService.complete( parsedDocument, position, snippetSupport ) ) ),
            asyncExecutor );
   }

   @Override
   public CompletableFuture<Either<List<InlineCompletionItem>, InlineCompletionList>> inlineCompletion(
         final InlineCompletionParams params ) {
      final String uri = params.getTextDocument().getUri();
      final Document document = documents.get( uri );
      if ( document == null ) {
         return CompletableFuture.completedFuture( Either.forLeft( List.of() ) );
      }
      return CompletableFuture.supplyAsync( () -> turtleParserService.withParsedDocument( document,
            parsedDocument -> Either.forLeft( turtleInlineCompletionService.inlineComplete( parsedDocument, params ) ) ), asyncExecutor );
   }

   private boolean supportsSnippets( final InitializeParams params ) {
      if ( params == null || params.getCapabilities() == null ) {
         return false;
      }
      final ClientCapabilities client = params.getCapabilities();
      if ( client.getTextDocument() == null || client.getTextDocument().getCompletion() == null ) {
         return false;
      }
      final CompletionItemCapabilities item = client.getTextDocument().getCompletion().getCompletionItem();
      return item != null && Boolean.TRUE.equals( item.getSnippetSupport() );
   }
}

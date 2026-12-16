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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.eclipse.esmf.turtle.languageserver.aspect.TestUtil.emptyParsedDocument;
import static org.eclipse.esmf.turtle.languageserver.aspect.TestUtil.parsedDocument;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

import org.eclipse.esmf.aspectmodel.ViolationReport;
import org.eclipse.esmf.aspectmodel.validation.ProcessingViolation;
import org.eclipse.esmf.test.TestAspect;
import org.eclipse.esmf.aspectmodel.resolver.github.ExternalModelFileCache;
import org.eclipse.esmf.turtle.languageserver.lsp.WorkDoneProgress;
import org.eclipse.esmf.turtle.languageserver.lsp.diagnostic.ViolationProvider;
import org.eclipse.esmf.turtle.languageserver.lsp.text.Document;
import org.eclipse.esmf.turtle.languageserver.lsp.text.ParsedDocument;
import org.eclipse.esmf.turtle.languageserver.lsp.text.TreeSitterTurtleParserService;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.eclipse.lsp4j.ProgressParams;
import org.eclipse.lsp4j.WorkDoneProgressBegin;
import org.eclipse.lsp4j.WorkDoneProgressEnd;
import org.eclipse.lsp4j.services.LanguageClient;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class ValidationCoordinatorTest {
   @Test
   void validatesChangedDocumentAsynchronouslyAndUpdatesCache() throws InterruptedException {
      final Document document = new Document( "test.ttl", "" );
      final ParsedDocument parsedDocument = new TreeSitterTurtleParserService().apply( document );
      final CountDownLatch callbackCalled = new CountDownLatch( 1 );
      final AtomicReference<ViolationReport> callbackReport = new AtomicReference<>();

      final BiConsumer<Document, ViolationReport> onValidationComplete =
            ( changedDocument, report ) -> {
               assertThat( changedDocument ).isSameAs( document );
               callbackReport.set( report );
               callbackCalled.countDown();
            };
      final List<ViolationProvider> violationProviders = List.of(
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument document1 ) {
                  return new ViolationReport( new ProcessingViolation( "processing violation" ) );
               }

               @Override
               public Type type() {
                  return Type.DELAYED;
               }
            } );
      final ValidationCoordinator coordinator = new ValidationCoordinator( violationProviders, onValidationComplete );

      try ( coordinator ) {
         coordinator.onDocumentOpened( parsedDocument );

         assertThat( callbackCalled.await( 5, TimeUnit.SECONDS ) ).isTrue();
         assertThat( callbackReport.get().violations() ).singleElement()
               .satisfies( diagnostic -> {
                  assertThat( diagnostic.code().code() ).isEqualTo( ProcessingViolation.ERROR_CODE );
                  assertThat( diagnostic.message() ).isEqualTo( "processing violation" );
               } );
      }
   }

   @Test
   void unexpectedValidationFailurePublishesSafeMessageAndLogsException() throws InterruptedException {
      final ParsedDocument parsedDocument = parsedDocument( TestAspect.ASPECT );
      final CountDownLatch callbackCalled = new CountDownLatch( 1 );
      final AtomicReference<ViolationReport> callbackReport = new AtomicReference<>();
      final RuntimeException failure = new RuntimeException( "secret internal details" );
      final Logger logger = (Logger) LoggerFactory.getLogger( ValidationCoordinator.class );
      final ListAppender<ILoggingEvent> appender = new ListAppender<>();
      appender.start();
      logger.addAppender( appender );

      final BiConsumer<Document, ViolationReport> onValidationComplete =
            ( changedDocument, report ) -> {
               assertThat( changedDocument ).isSameAs( parsedDocument.sourceDocument() );
               callbackReport.set( report );
               callbackCalled.countDown();
            };
      final List<ViolationProvider> violationProviders = List.of(
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument document ) {
                  throw failure;
               }

               @Override
               public Type type() {
                  return Type.DELAYED;
               }
            }
      );
      final ValidationCoordinator coordinator = new ValidationCoordinator( violationProviders, onValidationComplete );

      try ( coordinator ) {
         coordinator.onDocumentOpened( parsedDocument );

         assertThat( callbackCalled.await( 5, TimeUnit.SECONDS ) ).isTrue();
         assertThat( callbackReport.get().violations() ).singleElement()
               .satisfies( diagnostic -> {
                  assertThat( diagnostic.code().code() ).isEqualTo( ProcessingViolation.ERROR_CODE );
               } );
         assertThat( appender.list ).anySatisfy( event -> {
            assertThat( event.getLevel() ).isEqualTo( Level.ERROR );
            assertThat( event.getFormattedMessage() ).contains( "unexpected runtime failure" );
            assertThat( event.getThrowableProxy() ).isNotNull();
         } );
      } finally {
         logger.detachAppender( appender );
      }
   }

   @Test
   void onDocumentChangedRunsFastValidationAndSchedulesDelayedValidation() throws InterruptedException {
      final ParsedDocument parsedDocument = emptyParsedDocument();
      final CountDownLatch fastCallbackCalled = new CountDownLatch( 1 );
      final CountDownLatch delayedCallbackCalled = new CountDownLatch( 2 );
      final AtomicReference<ViolationReport> lastReport = new AtomicReference<>();

      final BiConsumer<Document, ViolationReport> onValidationComplete =
            ( _, report ) -> {
               lastReport.set( report );
               fastCallbackCalled.countDown();
               delayedCallbackCalled.countDown();
            };
      final List<ViolationProvider> violationProviders = List.of(
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument document ) {
                  return new ViolationReport( new ProcessingViolation( "fast validation", new RuntimeException() ) );
               }
            },
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument document ) {
                  return new ViolationReport( new ProcessingViolation( "delayed validation", new RuntimeException() ) );
               }

               @Override
               public Type type() {
                  return Type.DELAYED;
               }
            }
      );
      final ValidationCoordinator coordinator = new ValidationCoordinator( violationProviders, onValidationComplete );

      try ( coordinator ) {
         coordinator.onDocumentChanged( parsedDocument );

         assertThat( fastCallbackCalled.await( 1, TimeUnit.SECONDS ) ).isTrue();
         assertThat( lastReport.get().violations() ).hasSize( 1 );
         assertThat( lastReport.get().violations().getFirst().message() ).isEqualTo( "fast validation" );

         assertThat( delayedCallbackCalled.await( 6, TimeUnit.SECONDS ) ).isTrue();
         assertThat( lastReport.get().violations() ).hasSize( 2 );
      }
   }

   @Test
   void onDocumentSavedRunsFastValidationAndSchedulesDelayedValidation() throws InterruptedException {
      final ParsedDocument parsedDocument = emptyParsedDocument();
      final CountDownLatch fastCallbackCalled = new CountDownLatch( 1 );
      final CountDownLatch delayedCallbackCalled = new CountDownLatch( 2 );
      final List<String> validationTypes = new ArrayList<>();

      final BiConsumer<Document, ViolationReport> onValidationComplete =
            ( _, report ) -> {
               if ( !report.violations().isEmpty() ) {
                  validationTypes.add( report.violations().getFirst().message() );
               }
               fastCallbackCalled.countDown();
               delayedCallbackCalled.countDown();
            };
      final List<ViolationProvider> violationProviders = List.of(
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument document ) {
                  return new ViolationReport( new ProcessingViolation( "fast", new RuntimeException() ) );
               }
            },
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument document ) {
                  return new ViolationReport( new ProcessingViolation( "delayed", new RuntimeException() ) );
               }

               @Override
               public Type type() {
                  return Type.DELAYED;
               }
            }
      );
      final ValidationCoordinator coordinator = new ValidationCoordinator( violationProviders, onValidationComplete );

      try ( coordinator ) {
         coordinator.onDocumentSaved( parsedDocument );

         assertThat( fastCallbackCalled.await( 1, TimeUnit.SECONDS ) ).isTrue();
         assertThat( delayedCallbackCalled.await( 6, TimeUnit.SECONDS ) ).isTrue();
         assertThat( validationTypes ).contains( "fast", "delayed" );
      }
   }

   @Test
   void onDocumentClosedCancelsValidations() throws InterruptedException {
      final ParsedDocument parsedDocument = emptyParsedDocument();
      final AtomicInteger validationCount = new AtomicInteger( 0 );
      final CountDownLatch validationStarted = new CountDownLatch( 1 );

      final BiConsumer<Document, ViolationReport> onValidationComplete =
            ( _, _ ) -> validationCount.incrementAndGet();
      final List<ViolationProvider> violationProviders = List.of(
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument doc ) {
                  validationStarted.countDown();
                  try {
                     Thread.sleep( 2000 ); // Long-running validation
                  } catch ( final InterruptedException e ) {
                     Thread.currentThread().interrupt();
                  }
                  return new ViolationReport( new ProcessingViolation( "validation", new RuntimeException() ) );
               }

               @Override
               public Type type() {
                  return Type.DELAYED;
               }
            }
      );
      final ValidationCoordinator coordinator = new ValidationCoordinator( violationProviders, onValidationComplete );

      try ( coordinator ) {
         coordinator.onDocumentOpened( parsedDocument );
         assertThat( validationStarted.await( 1, TimeUnit.SECONDS ) ).isTrue();

         // Close document while validation is running
         coordinator.onDocumentClosed( parsedDocument.sourceDocument() );

         Thread.sleep( 500 );
         assertThat( validationCount.get() ).isZero(); // Validation should be canceled, callback not called
      }
   }

   @Test
   void onDocumentClosedHandlesNullDocument() {
      final BiConsumer<Document, ViolationReport> onValidationComplete = ( _, _ ) -> {};
      final ValidationCoordinator coordinator = new ValidationCoordinator( List.of(), onValidationComplete );

      try ( coordinator ) {
         assertThatCode( () -> {
            // noinspection DataFlowIssue
            coordinator.onDocumentClosed( null );
         } ).doesNotThrowAnyException();
      }
   }

   @Test
   void rapidDocumentChangesDebounceValidation() throws InterruptedException {
      final ParsedDocument parsedDocument = emptyParsedDocument();
      final AtomicInteger delayedValidationCount = new AtomicInteger( 0 );
      final CountDownLatch delayedValidationCalled = new CountDownLatch( 1 );

      final BiConsumer<Document, ViolationReport> onValidationComplete =
            ( _, report ) -> {
               if ( report.violations().stream().anyMatch( d -> d.message().equals( "delayed" ) ) ) {
                  delayedValidationCount.incrementAndGet();
                  delayedValidationCalled.countDown();
               }
            };
      final List<ViolationProvider> violationProviders = List.of(
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument doc ) {
                  return new ViolationReport( new ProcessingViolation( "delayed", new RuntimeException() ) );
               }

               @Override
               public Type type() {
                  return Type.DELAYED;
               }
            }
      );
      final ValidationCoordinator coordinator = new ValidationCoordinator( violationProviders, onValidationComplete );

      try ( coordinator ) {
         // Simulate rapid changes
         for ( int i = 0; i < 5; i++ ) {
            coordinator.onDocumentChanged( parsedDocument );
            Thread.sleep( 150 );
         }

         // Wait for delayed validation
         assertThat( delayedValidationCalled.await( 6, TimeUnit.SECONDS ) ).isTrue();

         // Only one delayed validation should have completed (debounced)
         Thread.sleep( 1000 );
         assertThat( delayedValidationCount.get() ).isEqualTo( 1 );
      }
   }

   @Test
   void fastAndDelayedValidationResultsAreMerged() throws InterruptedException {
      final ParsedDocument parsedDocument = emptyParsedDocument();
      final CountDownLatch callbackCalled = new CountDownLatch( 1 );
      final AtomicReference<ViolationReport> finalReport = new AtomicReference<>();

      final BiConsumer<Document, ViolationReport> onValidationComplete =
            ( _, report ) -> {
               if ( report.violations().size() == 2 ) {
                  finalReport.set( report );
                  callbackCalled.countDown();
               }
            };
      final List<ViolationProvider> violationProviders = List.of(
            _ -> new ViolationReport( new ProcessingViolation( "fast validation error", new RuntimeException() ) ),
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument document ) {
                  return new ViolationReport( new ProcessingViolation( "delayed validation error", new RuntimeException() ) );
               }

               @Override
               public Type type() {
                  return Type.DELAYED;
               }
            }
      );
      final ValidationCoordinator coordinator = new ValidationCoordinator( violationProviders, onValidationComplete );

      try ( coordinator ) {
         coordinator.onDocumentOpened( parsedDocument );

         assertThat( callbackCalled.await( 5, TimeUnit.SECONDS ) ).isTrue();
         assertThat( finalReport.get().violations() ).hasSize( 2 );
         assertThat( finalReport.get().violations() )
               .anySatisfy( d -> assertThat( d.message() ).isEqualTo( "fast validation error" ) )
               .anySatisfy( d -> assertThat( d.message() ).isEqualTo( "delayed validation error" ) );
      }
   }

   @Test
   void delayedValidationResultsAreMergedDuringFastValidation() throws InterruptedException {
      final ParsedDocument parsedDocument = emptyParsedDocument();
      final CountDownLatch delayedCallbackCalled = new CountDownLatch( 1 );
      final AtomicReference<ViolationReport> fastReport = new AtomicReference<>();

      final BiConsumer<Document, ViolationReport> onValidationComplete =
            ( _, report ) -> {
               if ( report.violations().stream().anyMatch( d -> d.message().equals( "fast validation error" ) ) ) {
                  fastReport.set( report );
               }
               if ( report.violations().stream().anyMatch( d -> d.message().equals( "delayed validation error" ) ) ) {
                  delayedCallbackCalled.countDown();
               }
            };
      final List<ViolationProvider> violationProviders = List.of(
            _ -> new ViolationReport( new ProcessingViolation( "fast validation error", new RuntimeException() ) ),
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument document ) {
                  return new ViolationReport( new ProcessingViolation( "delayed validation error", new RuntimeException() ) );
               }

               @Override
               public Type type() {
                  return Type.DELAYED;
               }
            }
      );
      final ValidationCoordinator coordinator = new ValidationCoordinator( violationProviders, onValidationComplete );

      try ( coordinator ) {
         coordinator.validateAsync( parsedDocument );

         assertThat( delayedCallbackCalled.await( 5, TimeUnit.SECONDS ) ).isTrue();
         coordinator.onDocumentChanged( parsedDocument );

         assertThat( fastReport.get().violations() ).hasSize( 2 );
         assertThat( fastReport.get().violations() )
               .anySatisfy( d -> assertThat( d.message() ).isEqualTo( "fast validation error" ) )
               .anySatisfy( d -> assertThat( d.message() ).isEqualTo( "delayed validation error" ) );
      }
   }

   @Test
   void multipleDiagnosticsProvidersOfSameTypeAreMerged() throws InterruptedException {
      final ParsedDocument parsedDocument = emptyParsedDocument();
      final CountDownLatch callbackCalled = new CountDownLatch( 1 );
      final AtomicReference<ViolationReport> finalReport = new AtomicReference<>();

      final BiConsumer<Document, ViolationReport> onValidationComplete =
            ( _, report ) -> {
               if ( report.violations().size() == 2 ) {
                  finalReport.set( report );
                  callbackCalled.countDown();
               }
            };
      final List<ViolationProvider> violationProviders = List.of(
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument doc ) {
                  return new ViolationReport( new ProcessingViolation( "fast provider 1", new RuntimeException() ) );
               }
            },
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument doc ) {
                  return new ViolationReport( new ProcessingViolation( "fast provider 2", new RuntimeException() ) );
               }
            }
      );
      final ValidationCoordinator coordinator = new ValidationCoordinator( violationProviders, onValidationComplete );

      try ( coordinator ) {
         coordinator.onDocumentChanged( parsedDocument );

         assertThat( callbackCalled.await( 2, TimeUnit.SECONDS ) ).isTrue();
         assertThat( finalReport.get().violations() ).hasSize( 2 );
         assertThat( finalReport.get().violations() )
               .anySatisfy( d -> assertThat( d.message() ).isEqualTo( "fast provider 1" ) )
               .anySatisfy( d -> assertThat( d.message() ).isEqualTo( "fast provider 2" ) );
      }
   }

   @Test
   void validationReturnsEmptyReportWhenNoDiagnosticsProviders() throws InterruptedException {
      final ParsedDocument parsedDocument = emptyParsedDocument();
      final CountDownLatch callbackCalled = new CountDownLatch( 1 );
      final AtomicReference<ViolationReport> report = new AtomicReference<>();

      final BiConsumer<Document, ViolationReport> onValidationComplete =
            ( _, diagnosticReport ) -> {
               report.set( diagnosticReport );
               callbackCalled.countDown();
            };
      final ValidationCoordinator coordinator = new ValidationCoordinator( List.of(), onValidationComplete );

      try ( coordinator ) {
         coordinator.onDocumentOpened( parsedDocument );

         assertThat( callbackCalled.await( 2, TimeUnit.SECONDS ) ).isTrue();
         assertThat( report.get().violations() ).isEmpty();
      }
   }

   @Test
   void cancellingValidationPreventsCallbackExecution() throws InterruptedException {
      final ParsedDocument parsedDocument = emptyParsedDocument();
      final AtomicInteger callbackCount = new AtomicInteger( 0 );
      final CountDownLatch validationStarted = new CountDownLatch( 1 );

      final BiConsumer<Document, ViolationReport> onValidationComplete =
            ( _, _ ) -> callbackCount.incrementAndGet();
      final List<ViolationProvider> violationProviders = List.of(
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument doc ) {
                  validationStarted.countDown();
                  try {
                     Thread.sleep( 3000 );
                  } catch ( final InterruptedException e ) {
                     Thread.currentThread().interrupt();
                  }
                  return new ViolationReport( new ProcessingViolation( "validation", new RuntimeException() ) );
               }

               @Override
               public Type type() {
                  return Type.DELAYED;
               }
            }
      );
      final ValidationCoordinator coordinator = new ValidationCoordinator( violationProviders, onValidationComplete );

      try ( coordinator ) {
         coordinator.onDocumentOpened( parsedDocument );
         assertThat( validationStarted.await( 1, TimeUnit.SECONDS ) ).isTrue();

         // Trigger another validation which should cancel the first one
         coordinator.onDocumentOpened( parsedDocument );

         Thread.sleep( 1000 );
         // Only the second validation should complete (the first was canceled)
         assertThat( callbackCount.get() ).isLessThanOrEqualTo( 1 );
      }
   }

   /**
    * Cached/materialized model files (e.g. SAMM meta model files opened via "go to definition") are
    * internal
    * structures the user never wrote, therefore no violation provider - neither fast nor delayed -
    * must run on them.
    */
   @Test
   void internalCachedModelFilesAreNotValidated() throws InterruptedException {
      final Path cachedFile = ExternalModelFileCache.materialize( "ValidationCoordinatorTest-internal.ttl", "# internal model" );
      final ParsedDocument cachedDocument = parsedDocument( cachedFile.toString(), "# internal model" );
      assertThat( ExternalModelFileCache.isCachedModelUri( cachedDocument.sourceDocument().uri() ) ).isTrue();

      final AtomicInteger providerInvocations = new AtomicInteger( 0 );
      final CountDownLatch callbackCalled = new CountDownLatch( 1 );
      final AtomicReference<ViolationReport> report = new AtomicReference<>();

      final BiConsumer<Document, ViolationReport> onValidationComplete =
            ( _, violationReport ) -> {
               report.set( violationReport );
               callbackCalled.countDown();
            };
      final List<ViolationProvider> violationProviders = List.of(
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument document ) {
                  providerInvocations.incrementAndGet();
                  return new ViolationReport( new ProcessingViolation( "fast", new RuntimeException() ) );
               }
            },
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument document ) {
                  providerInvocations.incrementAndGet();
                  return new ViolationReport( new ProcessingViolation( "delayed", new RuntimeException() ) );
               }

               @Override
               public Type type() {
                  return Type.DELAYED;
               }
            }
      );
      final ValidationCoordinator coordinator = new ValidationCoordinator( violationProviders, onValidationComplete );

      try ( coordinator ) {
         coordinator.onDocumentOpened( cachedDocument );

         assertThat( callbackCalled.await( 5, TimeUnit.SECONDS ) ).isTrue();
         assertThat( report.get().violations() ).isEmpty();
         assertThat( providerInvocations.get() ).isZero();
      }
   }

   @Test
   void documentsOutsideTheModelCacheAreValidated() throws InterruptedException {
      final ParsedDocument regularDocument = emptyParsedDocument();
      assertThat( ExternalModelFileCache.isCachedModelUri( regularDocument.sourceDocument().uri() ) ).isFalse();

      final AtomicInteger providerInvocations = new AtomicInteger( 0 );
      final CountDownLatch callbackCalled = new CountDownLatch( 1 );
      final AtomicReference<ViolationReport> report = new AtomicReference<>();

      final BiConsumer<Document, ViolationReport> onValidationComplete =
            ( _, violationReport ) -> {
               report.set( violationReport );
               callbackCalled.countDown();
            };
      final List<ViolationProvider> violationProviders = List.of(
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument document ) {
                  providerInvocations.incrementAndGet();
                  return new ViolationReport( new ProcessingViolation( "delayed", new RuntimeException() ) );
               }

               @Override
               public Type type() {
                  return Type.DELAYED;
               }
            }
      );
      final ValidationCoordinator coordinator = new ValidationCoordinator( violationProviders, onValidationComplete );

      try ( coordinator ) {
         coordinator.onDocumentOpened( regularDocument );

         assertThat( callbackCalled.await( 5, TimeUnit.SECONDS ) ).isTrue();
         assertThat( report.get().violations() ).singleElement()
               .satisfies( violation -> assertThat( violation.message() ).isEqualTo( "delayed" ) );
         assertThat( providerInvocations.get() ).isEqualTo( 1 );
      }
   }

   @Test
   void delayedValidationReportsProgressToClient() throws InterruptedException {
      final List<Object> progressNotifications = new CopyOnWriteArrayList<>();
      final WorkDoneProgress progress = enabledProgress( progressNotifications );
      final CountDownLatch callbackCalled = new CountDownLatch( 1 );
      final List<ViolationProvider> violationProviders = List.of(
            new ViolationProvider() {
               @Override
               public ViolationReport validate( final ParsedDocument document ) {
                  return ViolationReport.EMPTY;
               }

               @Override
               public Type type() {
                  return Type.DELAYED;
               }
            }
      );

      try ( final ValidationCoordinator coordinator = new ValidationCoordinator( violationProviders,
            ( _, _ ) -> callbackCalled.countDown(), null, progress ) ) {
         coordinator.onDocumentOpened( emptyParsedDocument() );

         assertThat( callbackCalled.await( 5, TimeUnit.SECONDS ) ).isTrue();
         assertThat( progressNotifications ).hasSize( 2 );
         assertThat( progressNotifications.get( 0 ) ).isInstanceOfSatisfying( WorkDoneProgressBegin.class,
               begin -> assertThat( begin.getTitle() ).startsWith( "Validating test.ttl in" ) );
         assertThat( progressNotifications.get( 1 ) ).isInstanceOfSatisfying( WorkDoneProgressEnd.class,
               end -> assertThat( end.getMessage() ).isEqualTo( "Model validation complete" ) );
      }
   }

   @Test
   void closingDocumentDuringDebounceEndsProgress() throws InterruptedException {
      final List<Object> progressNotifications = new CopyOnWriteArrayList<>();
      final CountDownLatch progressStarted = new CountDownLatch( 1 );
      final LanguageClient client = (LanguageClient) Proxy.newProxyInstance( ValidationCoordinatorTest.class.getClassLoader(),
            new Class<?>[] { LanguageClient.class }, ( proxy, method, args ) -> switch ( method.getName() ) {
               case "createProgress" -> CompletableFuture.completedFuture( null );
               case "notifyProgress" -> {
                  final Object notification = ( (ProgressParams) args[0] ).getValue().getLeft();
                  progressNotifications.add( notification );
                  if ( notification instanceof WorkDoneProgressBegin ) {
                     progressStarted.countDown();
                  }
                  yield null;
               }
               default -> null;
            } );
      final WorkDoneProgress progress = new WorkDoneProgress();
      progress.enable( client );
      final ParsedDocument document = emptyParsedDocument();

      try ( final ValidationCoordinator coordinator = new ValidationCoordinator( List.of(), ( _, _ ) -> {}, null, progress ) ) {
         coordinator.onDocumentChanged( document );
         assertThat( progressStarted.await( 1, TimeUnit.SECONDS ) ).isTrue();
         coordinator.onDocumentClosed( document.sourceDocument() );

         assertThat( progressNotifications ).hasSize( 2 );
         assertThat( progressNotifications.get( 0 ) ).isInstanceOf( WorkDoneProgressBegin.class );
         assertThat( progressNotifications.get( 1 ) ).isInstanceOf( WorkDoneProgressEnd.class );
      }
   }

   @Test
   void exemptDocumentDoesNotReportProgressToClient() throws InterruptedException {
      final List<Object> progressNotifications = new CopyOnWriteArrayList<>();
      final WorkDoneProgress progress = enabledProgress( progressNotifications );
      final Path cachedFile = ExternalModelFileCache.materialize( "ValidationCoordinatorTest-progress-exempt.ttl", "# internal model" );
      final ParsedDocument cachedDocument = parsedDocument( cachedFile.toString(), "# internal model" );
      final CountDownLatch callbackCalled = new CountDownLatch( 1 );

      try ( final ValidationCoordinator coordinator = new ValidationCoordinator( List.of(),
            ( _, _ ) -> callbackCalled.countDown(), null, progress ) ) {
         coordinator.onDocumentOpened( cachedDocument );

         assertThat( callbackCalled.await( 5, TimeUnit.SECONDS ) ).isTrue();
         assertThat( progressNotifications ).isEmpty();
      }
   }

   @Test
   void beginPendingValidationStartsProgressImmediatelyWhilePreviousValidationBlocks() throws InterruptedException {
      final List<Object> progressNotifications = new CopyOnWriteArrayList<>();
      final CountDownLatch secondProgressStarted = new CountDownLatch( 1 );
      final LanguageClient client = (LanguageClient) Proxy.newProxyInstance( ValidationCoordinatorTest.class.getClassLoader(),
            new Class<?>[] { LanguageClient.class }, ( proxy, method, args ) -> switch ( method.getName() ) {
               case "createProgress" -> CompletableFuture.completedFuture( null );
               case "notifyProgress" -> {
                  final Object notification = ( (ProgressParams) args[0] ).getValue().getLeft();
                  progressNotifications.add( notification );
                  if ( notification instanceof final WorkDoneProgressBegin begin && begin.getTitle().contains( "second.ttl" ) ) {
                     secondProgressStarted.countDown();
                  }
                  yield null;
               }
               default -> null;
            } );
      final WorkDoneProgress progress = new WorkDoneProgress();
      progress.enable( client );

      final CountDownLatch firstStarted = new CountDownLatch( 1 );
      final CountDownLatch releaseFirst = new CountDownLatch( 1 );
      final CountDownLatch allCompleted = new CountDownLatch( 2 );
      final List<ViolationProvider> providers = List.of( new ViolationProvider() {
         @Override
         public ViolationReport validate( final ParsedDocument document ) {
            if ( document.getUri().toString().endsWith( "first.ttl" ) ) {
               firstStarted.countDown();
               try {
                  releaseFirst.await( 5, TimeUnit.SECONDS );
               } catch ( final InterruptedException exception ) {
                  Thread.currentThread().interrupt();
               }
            }
            return ViolationReport.EMPTY;
         }

         @Override
         public Type type() {
            return Type.DELAYED;
         }
      } );

      final ParsedDocument firstDoc = parsedDocument( "/tmp/first.ttl", "" );
      final ParsedDocument secondDoc = parsedDocument( "/tmp/second.ttl", "" );

      try ( final ValidationCoordinator coordinator = new ValidationCoordinator( providers,
            ( _, _ ) -> allCompleted.countDown(), null, progress ) ) {
         coordinator.onDocumentOpened( firstDoc );
         assertThat( firstStarted.await( 5, TimeUnit.SECONDS ) ).isTrue();

         coordinator.beginPendingValidation( secondDoc.sourceDocument() );
         assertThat( secondProgressStarted.await( 2, TimeUnit.SECONDS ) ).isTrue();

         coordinator.onDocumentOpened( secondDoc );
         coordinator.finishPendingValidation( secondDoc.sourceDocument() );

         releaseFirst.countDown();
         assertThat( allCompleted.await( 5, TimeUnit.SECONDS ) ).isTrue();
         assertThat( progressNotifications.stream().filter( WorkDoneProgressBegin.class::isInstance ).count() ).isEqualTo( 2 );
         assertThat( progressNotifications.stream().filter( WorkDoneProgressEnd.class::isInstance ).count() ).isEqualTo( 2 );
      }
   }

   @Test
   void finishPendingValidationEndsProgressWhenNoValidationWasSubmitted() throws InterruptedException {
      final List<Object> progressNotifications = new CopyOnWriteArrayList<>();
      final CountDownLatch progressStarted = new CountDownLatch( 1 );
      final LanguageClient client = (LanguageClient) Proxy.newProxyInstance( ValidationCoordinatorTest.class.getClassLoader(),
            new Class<?>[] { LanguageClient.class }, ( proxy, method, args ) -> switch ( method.getName() ) {
               case "createProgress" -> CompletableFuture.completedFuture( null );
               case "notifyProgress" -> {
                  final Object notification = ( (ProgressParams) args[0] ).getValue().getLeft();
                  progressNotifications.add( notification );
                  if ( notification instanceof WorkDoneProgressBegin ) {
                     progressStarted.countDown();
                  }
                  yield null;
               }
               default -> null;
            } );
      final WorkDoneProgress progress = new WorkDoneProgress();
      progress.enable( client );
      final ParsedDocument document = emptyParsedDocument();

      try ( final ValidationCoordinator coordinator = new ValidationCoordinator( List.of(), ( _, _ ) -> {}, null, progress ) ) {
         coordinator.beginPendingValidation( document.sourceDocument() );
         assertThat( progressStarted.await( 2, TimeUnit.SECONDS ) ).isTrue();

         coordinator.finishPendingValidation( document.sourceDocument() );

         assertThat( progressNotifications ).hasSize( 2 );
         assertThat( progressNotifications.get( 0 ) ).isInstanceOf( WorkDoneProgressBegin.class );
         assertThat( progressNotifications.get( 1 ) ).isInstanceOf( WorkDoneProgressEnd.class );
      }
   }

   private static WorkDoneProgress enabledProgress( final List<Object> notifications ) {
      final LanguageClient client = (LanguageClient) Proxy.newProxyInstance( ValidationCoordinatorTest.class.getClassLoader(),
            new Class<?>[] { LanguageClient.class }, ( proxy, method, args ) -> switch ( method.getName() ) {
               case "createProgress" -> CompletableFuture.completedFuture( null );
               case "notifyProgress" -> {
                  notifications.add( ( (ProgressParams) args[0] ).getValue().getLeft() );
                  yield null;
               }
               default -> null;
            } );
      final WorkDoneProgress progress = new WorkDoneProgress();
      progress.enable( client );
      return progress;
   }
}

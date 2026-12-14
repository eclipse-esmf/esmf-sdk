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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.eclipse.esmf.turtle.languageserver.lsp.ResolutionStrategyService;
import org.eclipse.esmf.turtle.languageserver.lsp.WorkDoneProgress;
import org.eclipse.esmf.turtle.languageserver.turtle.index.ExternalIndexService;
import org.eclipse.esmf.turtle.languageserver.turtle.index.WorkspaceIndexService;

import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.MessageActionItem;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.ProgressParams;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.ShowMessageRequestParams;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.WorkDoneProgressBegin;
import org.eclipse.lsp4j.WorkDoneProgressCreateParams;
import org.eclipse.lsp4j.WorkDoneProgressEnd;
import org.eclipse.lsp4j.services.LanguageClient;
import org.junit.jupiter.api.Test;

class TurtleTextDocumentServiceTest {
   static TurtleTextDocumentService newTextDocumentService() {
      final ResolutionStrategyService resolutionStrategyService = new ResolutionStrategyService();
      final WorkDoneProgress workDoneProgress = new WorkDoneProgress();
      return new TurtleTextDocumentService( resolutionStrategyService, new WorkspaceIndexService( workDoneProgress ),
            new ExternalIndexService( resolutionStrategyService, workDoneProgress ), workDoneProgress );
   }

   @Test
   void renamingDocumentClearsOldDiagnosticsAndPublishesNewDiagnostics() throws InterruptedException {
      final String oldUri = "file:///old.ttl";
      final String newUri = "file:///new.ttl";
      final String content = """
         <urn:subject> <urn:predicate> .
         <urn:other> <urn:predicate> .
         """;
      final BlockingQueue<PublishDiagnosticsParams> published = new LinkedBlockingQueue<>();
      final TurtleTextDocumentService service = newTextDocumentService();
      service.connect( new LanguageClient() {
         @Override
         public void telemetryEvent( final Object object ) {}

         @Override
         public void publishDiagnostics( final PublishDiagnosticsParams diagnostics ) {
            published.add( diagnostics );
         }

         @Override
         public void showMessage( final MessageParams messageParams ) {}

         @Override
         public CompletableFuture<MessageActionItem> showMessageRequest( final ShowMessageRequestParams requestParams ) {
            return CompletableFuture.completedFuture( null );
         }

         @Override
         public void logMessage( final MessageParams message ) {}
      } );

      try {
         service.didOpen( new DidOpenTextDocumentParams( new TextDocumentItem( oldUri, "turtle", 1, content ) ) );
         final PublishDiagnosticsParams original = published.poll( 5, TimeUnit.SECONDS );
         assertThat( original ).isNotNull();
         assertThat( original.getUri() ).isEqualTo( oldUri );
         assertThat( original.getDiagnostics() ).hasSize( 2 );

         service.didClose( new DidCloseTextDocumentParams( new TextDocumentIdentifier( oldUri ) ) );
         service.didOpen( new DidOpenTextDocumentParams( new TextDocumentItem( newUri, "turtle", 1, content ) ) );

         final PublishDiagnosticsParams cleared = published.poll( 5, TimeUnit.SECONDS );
         assertThat( cleared ).isNotNull();
         assertThat( cleared.getUri() ).isEqualTo( oldUri );
         assertThat( cleared.getDiagnostics() ).isEmpty();

         final PublishDiagnosticsParams renamed = published.poll( 5, TimeUnit.SECONDS );
         assertThat( renamed ).isNotNull();
         assertThat( renamed.getUri() ).isEqualTo( newUri );
         assertThat( renamed.getDiagnostics() ).isEqualTo( original.getDiagnostics() );
      } finally {
         service.shutdown();
      }
   }

   @Test
   void didOpenReturnsWithoutBlockingProgressCreateHandshake() throws InterruptedException {
      final ResolutionStrategyService resolutionStrategyService = new ResolutionStrategyService();
      final WorkDoneProgress workDoneProgress = new WorkDoneProgress();
      final TurtleTextDocumentService service = new TurtleTextDocumentService( resolutionStrategyService,
            new WorkspaceIndexService( workDoneProgress ),
            new ExternalIndexService( resolutionStrategyService, workDoneProgress ), workDoneProgress );
      final CompletableFuture<Void> createProgressResponse = new CompletableFuture<>();
      final CountDownLatch createProgressRequested = new CountDownLatch( 1 );
      final BlockingQueue<Object> progressNotifications = new LinkedBlockingQueue<>();
      final LanguageClient client = new LanguageClient() {
         @Override
         public void telemetryEvent( final Object object ) {}

         @Override
         public void publishDiagnostics( final PublishDiagnosticsParams diagnostics ) {}

         @Override
         public void showMessage( final MessageParams messageParams ) {}

         @Override
         public CompletableFuture<MessageActionItem> showMessageRequest( final ShowMessageRequestParams requestParams ) {
            return CompletableFuture.completedFuture( null );
         }

         @Override
         public void logMessage( final MessageParams message ) {}

         @Override
         public CompletableFuture<Void> createProgress( final WorkDoneProgressCreateParams params ) {
            createProgressRequested.countDown();
            return createProgressResponse;
         }

         @Override
         public void notifyProgress( final ProgressParams params ) {
            progressNotifications.add( params.getValue().getLeft() );
         }
      };
      workDoneProgress.enable( client );
      service.connect( client );

      try {
         service.didOpen( new DidOpenTextDocumentParams(
               new TextDocumentItem( "file:///progress-test.ttl", "turtle", 1, "<urn:subject> <urn:predicate> ." ) ) );
         assertThat( createProgressRequested.await( 5, TimeUnit.SECONDS ) ).isTrue();
         createProgressResponse.complete( null );

         final Object begin = progressNotifications.poll( 5, TimeUnit.SECONDS );
         final Object end = progressNotifications.poll( 5, TimeUnit.SECONDS );
         assertThat( begin ).isInstanceOfSatisfying( WorkDoneProgressBegin.class,
               b -> assertThat( b.getTitle() ).startsWith( "Validating progress-test.ttl in" ) );
         assertThat( end ).isInstanceOf( WorkDoneProgressEnd.class );
      } finally {
         service.shutdown();
      }
   }
}

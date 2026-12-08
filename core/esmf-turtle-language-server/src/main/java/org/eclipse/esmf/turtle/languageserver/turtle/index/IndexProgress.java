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

package org.eclipse.esmf.turtle.languageserver.turtle.index;

import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.lsp4j.ProgressParams;
import org.eclipse.lsp4j.WorkDoneProgressBegin;
import org.eclipse.lsp4j.WorkDoneProgressCreateParams;
import org.eclipse.lsp4j.WorkDoneProgressEnd;
import org.eclipse.lsp4j.WorkDoneProgressNotification;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.services.LanguageClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reports the progress of index updates to the client using server-initiated LSP work done
 * progress, which clients usually display non-intrusively (e.g. in the status bar). Does nothing
 * until {@link #enable(LanguageClient)} is called for a client that supports work done progress.
 */
public class IndexProgress {
   private static final Logger LOG = LoggerFactory.getLogger( IndexProgress.class );
   private static final long CREATE_TIMEOUT_SECONDS = 5;

   private volatile LanguageClient client;

   public void enable( final LanguageClient client ) {
      this.client = client;
   }

   public Task begin( final String title ) {
      final LanguageClient currentClient = client;
      if ( currentClient == null ) {
         return Task.NONE;
      }
      final Either<String, Integer> token = Either.forLeft( "esmf-index-" + UUID.randomUUID() );
      try {
         // The token must not be used before the client acknowledged its creation
         currentClient.createProgress( new WorkDoneProgressCreateParams( token ) ).get( CREATE_TIMEOUT_SECONDS, TimeUnit.SECONDS );
      } catch ( final InterruptedException exception ) {
         Thread.currentThread().interrupt();
         return Task.NONE;
      } catch ( final ExecutionException | TimeoutException | RuntimeException exception ) {
         LOG.debug( "[index-progress] could not create progress: {}", exception.getMessage() );
         return Task.NONE;
      }
      final WorkDoneProgressBegin begin = new WorkDoneProgressBegin();
      begin.setTitle( title );
      begin.setCancellable( false );
      final Task task = new Task( currentClient, token );
      task.notify( Either.forLeft( begin ) );
      return task;
   }

   public static class Task {
      static final Task NONE = new Task( null, null );

      private final LanguageClient client;
      private final Either<String, Integer> token;

      private Task( final LanguageClient client, final Either<String, Integer> token ) {
         this.client = client;
         this.token = token;
      }

      public void end( final String message ) {
         final WorkDoneProgressEnd end = new WorkDoneProgressEnd();
         end.setMessage( message );
         notify( Either.forLeft( end ) );
      }

      private void notify( final Either<WorkDoneProgressNotification, Object> value ) {
         if ( client == null ) {
            return;
         }
         try {
            client.notifyProgress( new ProgressParams( token, value ) );
         } catch ( final RuntimeException exception ) {
            LOG.debug( "[index-progress] could not notify progress: {}", exception.getMessage() );
         }
      }
   }
}

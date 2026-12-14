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

import java.net.URI;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.eclipse.esmf.aspectmodel.AspectModelFile;
import org.eclipse.esmf.aspectmodel.resolver.ResolutionStrategy;
import org.eclipse.esmf.turtle.languageserver.lsp.ResolutionStrategyService;
import org.eclipse.esmf.turtle.languageserver.lsp.WorkDoneProgress;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Maintains the {@link ModelIndex} of the model files provided by the external resolution
 * strategies (MetaModelStrategy, custom strategies registered via the
 * {@link org.eclipse.esmf.aspectmodel.service.ExtensionService} and configured GitHub
 * repositories). Index is updated periodically
 */
public class ExternalIndexService implements AutoCloseable {
   static final Duration POLLING_INTERVAL = Duration.ofMinutes( 5 );
   private static final Logger LOG = LoggerFactory.getLogger( ExternalIndexService.class );

   private final ResolutionStrategyService resolutionStrategyService;
   private final ModelIndexCache cache;
   private final WorkDoneProgress progress;
   private final ModelIndex index = new ModelIndex();
   private final ModelFileIndexer indexer = new ModelFileIndexer();
   private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor( runnable -> {
      final Thread thread = new Thread( runnable, "external-index-worker" );
      thread.setDaemon( true );
      return thread;
   } );
   // Accessed only by the scheduler thread
   private boolean changedSinceStore;

   public ExternalIndexService( final ResolutionStrategyService resolutionStrategyService, final WorkDoneProgress progress ) {
      this( resolutionStrategyService, new ModelIndexCache( "external" ), progress );
   }

   ExternalIndexService( final ResolutionStrategyService resolutionStrategyService, final ModelIndexCache cache,
         final WorkDoneProgress progress ) {
      this.resolutionStrategyService = resolutionStrategyService;
      this.cache = cache;
      this.progress = progress;
   }

   public ModelIndex index() {
      return index;
   }

   public void start() {
      scheduler.execute( () -> index.putAll( cache.load() ) );
      scheduler.scheduleWithFixedDelay( this::refresh, 0, POLLING_INTERVAL.toMillis(), TimeUnit.MILLISECONDS );
   }


   public CompletableFuture<Integer> requestRefresh() {
      return CompletableFuture.supplyAsync( this::refresh, scheduler );
   }

   public CompletableFuture<Integer> requestRebuild() {
      return CompletableFuture.supplyAsync( () -> refresh( true ), scheduler );
   }

   int refresh() {
      return refresh( false );
   }

   int refresh( final boolean rebuild ) {
      final WorkDoneProgress.Task task = progress.begin( "Indexing external Model sources" );
      int indexedCount = 0;
      try {
         if ( rebuild ) {
            cache.clear();
         }
         indexedCount = refreshIndex( rebuild );
      } finally {
         task.end( "Indexed " + indexedCount + " external Model files" );
      }
      return indexedCount;
   }

   private int refreshIndex( final boolean rebuild ) {
      final Set<URI> indexedFiles = new HashSet<>();
      boolean complete = true;
      for ( final ResolutionStrategy strategy : resolutionStrategyService.externalStrategies() ) {
         try {
            strategy.loadContents().takeWhile( file -> !Thread.currentThread().isInterrupted() )
                  .forEach( file -> indexedFiles.add( update( file, rebuild ) ) );
         } catch ( final RuntimeException exception ) {
            // Keep the previous entries of a temporarily unavailable source (e.g. offline)
            // instead of dropping them
            complete = false;
            LOG.warn( "[index] failed to load external contents strategy={}", strategy, exception );
         }
      }
      if ( Thread.currentThread().isInterrupted() ) {
         return indexedFiles.size();
      }
      if ( complete ) {
         changedSinceStore |= index.retain( indexedFiles );
      }
      if ( changedSinceStore ) {
         cache.store( index.files() );
         changedSinceStore = false;
      }
      LOG.debug( "[index] external indexed files={}", indexedFiles.size() );
      return indexedFiles.size();
   }

   private URI update( final AspectModelFile file, final boolean rebuild ) {
      final String contentHash = ModelFileIndex.contentHash( file.sourceRepresentation() );
      final ModelFileIndex fileIndex = index.get( file.sourceUri() )
            .filter( existing -> !rebuild && existing.contentHash().equals( contentHash ) )
            .orElseGet( () -> {
               changedSinceStore = true;
               return indexer.index( file.sourceUri(), file.sourceRepresentation() );
            } );
      index.put( fileIndex );
      return fileIndex.uri();
   }

   @Override
   public void close() {
      scheduler.shutdownNow();
      try {
         if ( scheduler.awaitTermination( 5, TimeUnit.SECONDS ) ) {
            indexer.close();
         }
      } catch ( final InterruptedException exception ) {
         Thread.currentThread().interrupt();
      }
   }
}

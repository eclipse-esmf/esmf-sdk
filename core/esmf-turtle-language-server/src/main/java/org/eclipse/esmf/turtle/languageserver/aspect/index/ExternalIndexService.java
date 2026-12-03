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

package org.eclipse.esmf.turtle.languageserver.aspect.index;

import java.net.URI;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.eclipse.esmf.aspectmodel.AspectModelFile;
import org.eclipse.esmf.aspectmodel.resolver.ResolutionStrategy;
import org.eclipse.esmf.turtle.languageserver.lsp.ResolutionStrategyService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Maintains the {@link ModelIndex} of the model files provided by the external resolution strategies
 * (MetaModelStrategy, custom strategies registered via the {@link org.eclipse.esmf.aspectmodel.service.ExtensionService} and
 * configured GitHub repositories). Index is updated periodically
 */
public class ExternalIndexService implements AutoCloseable {
   static final Duration POLLING_INTERVAL = Duration.ofMinutes( 5 );
   private static final Logger LOG = LoggerFactory.getLogger( ExternalIndexService.class );

   private final ResolutionStrategyService resolutionStrategyService;
   private final ModelIndexCache cache;
   private final ModelIndex index = new ModelIndex();
   private final ModelFileIndexer indexer = new ModelFileIndexer();
   private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor( runnable -> {
      final Thread thread = new Thread( runnable, "external-index-worker" );
      thread.setDaemon( true );
      return thread;
   } );

   public ExternalIndexService( final ResolutionStrategyService resolutionStrategyService ) {
      this( resolutionStrategyService, new ModelIndexCache( "external" ) );
   }

   ExternalIndexService( final ResolutionStrategyService resolutionStrategyService, final ModelIndexCache cache ) {
      this.resolutionStrategyService = resolutionStrategyService;
      this.cache = cache;
   }

   public ModelIndex index() {
      return index;
   }

   public void start() {
      scheduler.execute( () -> index.putAll( cache.load() ) );
      scheduler.scheduleWithFixedDelay( this::refresh, 0, POLLING_INTERVAL.toMillis(), TimeUnit.MILLISECONDS );
   }

   public void requestRefresh() {
      scheduler.execute( this::refresh );
   }

   void refresh() {
      final Set<URI> indexedFiles = new HashSet<>();
      boolean complete = true;
      for ( final ResolutionStrategy strategy : resolutionStrategyService.externalStrategies() ) {
         try {
            strategy.loadContents().takeWhile( file -> !Thread.currentThread().isInterrupted() )
                  .forEach( file -> indexedFiles.add( update( file ) ) );
         } catch ( final RuntimeException exception ) {
            // Keep the previous entries of a temporarily unavailable source (e.g. offline) instead of dropping them
            complete = false;
            LOG.warn( "[external-index] could not load contents of {}: ", strategy, exception);
         }
      }
      if ( Thread.currentThread().isInterrupted() ) {
         return;
      }
      if ( complete ) {
         index.retain( indexedFiles );
      }
      cache.store( index.files() );
      LOG.debug( "[external-index] indexed {} files", indexedFiles.size() );
   }

   private URI update( final AspectModelFile file ) {
      final String contentHash = ModelFileIndex.contentHash( file.sourceRepresentation() );
      final ModelFileIndex fileIndex = index.get( file.sourceUri() )
            .filter( existing -> existing.contentHash().equals( contentHash ) )
            .orElseGet( () -> indexer.index( file.sourceUri(), file.sourceRepresentation() ) );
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

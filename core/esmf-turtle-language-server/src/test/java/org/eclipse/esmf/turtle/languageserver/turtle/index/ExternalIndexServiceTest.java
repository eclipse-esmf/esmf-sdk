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

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.eclipse.esmf.aspectmodel.AspectModelFile;
import org.eclipse.esmf.aspectmodel.resolver.FileSystemStrategy;
import org.eclipse.esmf.aspectmodel.resolver.ResolutionStrategy;
import org.eclipse.esmf.samm.KnownVersion;
import org.eclipse.esmf.turtle.languageserver.lsp.ResolutionStrategyService;
import org.eclipse.esmf.turtle.languageserver.turtle.index.ExternalIndexService;
import org.eclipse.esmf.turtle.languageserver.turtle.index.IndexProgress;
import org.eclipse.esmf.turtle.languageserver.turtle.index.ModelFileIndex;
import org.eclipse.esmf.turtle.languageserver.turtle.index.ModelFileIndexer;
import org.eclipse.esmf.turtle.languageserver.turtle.index.ModelIndexCache;

import org.eclipse.lsp4j.ProgressParams;
import org.eclipse.lsp4j.WorkDoneProgressBegin;
import org.eclipse.lsp4j.WorkDoneProgressEnd;
import org.eclipse.lsp4j.services.LanguageClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

class ExternalIndexServiceTest {
   @TempDir( cleanup = CleanupMode.NEVER )
   Path tempDir;

   @Test
   void refreshIndexesMetaModel() {
      final ExternalIndexService service = new ExternalIndexService( new ResolutionStrategyService(), cache(), new IndexProgress() );

      service.refresh();

      final String unitNamespace = "urn:samm:org.eclipse.esmf.samm:unit:" + KnownVersion.getLatest().toVersionString() + "#";
      assertThat( service.index().locations( ModelFileIndex.Kind.DEFINITION, unitNamespace + "piece" ) ).hasSize( 1 );
      service.close();
   }

   @Test
   void refreshMaintainsIndexOfCustomStrategies() throws Exception {
      final Path namespace = Files.createDirectories( tempDir.resolve( "models/org.example/1.0.0" ) );
      final Path model = Files.writeString( namespace.resolve( "Model.ttl" ), """
         @prefix : <urn:samm:org.example:1.0.0#> .
         :Element a :Type .
         """ );
      final AtomicBoolean available = new AtomicBoolean( true );
      final ResolutionStrategy strategy = new FileSystemStrategy( tempDir.resolve( "models" ) ) {
         @Override
         public Stream<AspectModelFile> loadContents() {
            if ( !available.get() ) {
               throw new IllegalStateException( "offline" );
            }
            return super.loadContents();
         }
      };
      final ExternalIndexService service = new ExternalIndexService( new ResolutionStrategyService() {
         @Override
         public List<ResolutionStrategy> externalStrategies() {
            return List.of( strategy );
         }
      }, cache(), new IndexProgress() );

      service.refresh();
      assertThat( service.index().get( model.toUri() ) ).isPresent();

      available.set( false );
      service.refresh();
      assertThat( service.index().get( model.toUri() ) ).as( "kept while source is unavailable" ).isPresent();

      available.set( true );
      Files.delete( model );
      service.refresh();
      assertThat( service.index().get( model.toUri() ) ).as( "dropped after removal from source" ).isEmpty();
      service.close();
   }

   @Test
   void rebuildIndexesUnchangedFilesAgain() throws Exception {
      final Path namespace = Files.createDirectories( tempDir.resolve( "models/org.example/1.0.0" ) );
      final Path model = Files.writeString( namespace.resolve( "Model.ttl" ), """
         @prefix : <urn:samm:org.example:1.0.0#> .
         :Element a :Type .
         """ );
      final ResolutionStrategy strategy = new FileSystemStrategy( tempDir.resolve( "models" ) );
      final ExternalIndexService service = new ExternalIndexService( new ResolutionStrategyService() {
         @Override
         public List<ResolutionStrategy> externalStrategies() {
            return List.of( strategy );
         }
      }, cache(), new IndexProgress() );
      service.refresh();
      final ModelFileIndex indexed = service.index().get( model.toUri() ).orElseThrow();

      service.refresh();
      assertThat( service.index().get( model.toUri() ) ).as( "reused on refresh" ).get().isSameAs( indexed );

      assertThat( service.requestRebuild().get( 30, TimeUnit.SECONDS ) ).isEqualTo( 1 );
      assertThat( service.index().get( model.toUri() ) ).as( "indexed again on rebuild" ).get().isNotSameAs( indexed );
      service.close();
   }

   @Test
   void refreshReportsProgressToClient() {
      final List<Object> progress = new CopyOnWriteArrayList<>();
      final LanguageClient client = (LanguageClient) Proxy.newProxyInstance( getClass().getClassLoader(),
            new Class<?>[] { LanguageClient.class }, ( proxy, method, args ) -> switch ( method.getName() ) {
               case "createProgress" -> CompletableFuture.completedFuture( null );
               case "notifyProgress" -> {
                  progress.add( ( (ProgressParams) args[0] ).getValue().getLeft() );
                  yield null;
               }
               default -> null;
            } );
      final IndexProgress indexProgress = new IndexProgress();
      indexProgress.enable( client );
      final ExternalIndexService service = new ExternalIndexService( new ResolutionStrategyService() {
         @Override
         public List<ResolutionStrategy> externalStrategies() {
            return List.of();
         }
      }, cache(), indexProgress );

      service.refresh();

      assertThat( progress ).hasSize( 2 );
      assertThat( progress.get( 0 ) ).isInstanceOfSatisfying( WorkDoneProgressBegin.class,
            begin -> assertThat( begin.getTitle() ).isEqualTo( "Indexing external Model sources" ) );
      assertThat( progress.get( 1 ) ).isInstanceOfSatisfying( WorkDoneProgressEnd.class,
            end -> assertThat( end.getMessage() ).isEqualTo( "Indexed 0 external Model files" ) );
      service.close();
   }

   @Test
   void indexIsOnlyStoredWhenChanged() throws Exception {
      final Path namespace = Files.createDirectories( tempDir.resolve( "models/org.example/1.0.0" ) );
      final Path model = Files.writeString( namespace.resolve( "Model.ttl" ), """
         @prefix : <urn:samm:org.example:1.0.0#> .
         :Element a :Type .
         """ );
      final ModelFileIndex cachedModel;
      try ( final ModelFileIndexer indexer = new ModelFileIndexer() ) {
         cachedModel = indexer.index( model.toUri(), Files.readString( model ) );
      }
      cache().store( List.of( cachedModel ) );
      final AtomicInteger stores = new AtomicInteger();
      final ModelIndexCache countingCache = new ModelIndexCache( tempDir.resolve( "external.json" ) ) {
         @Override
         public synchronized void store( final Collection<ModelFileIndex> fileIndexes ) {
            stores.incrementAndGet();
            super.store( fileIndexes );
         }
      };
      final ResolutionStrategy strategy = new FileSystemStrategy( tempDir.resolve( "models" ) );
      final ExternalIndexService service = new ExternalIndexService( new ResolutionStrategyService() {
         @Override
         public List<ResolutionStrategy> externalStrategies() {
            return List.of( strategy );
         }
      }, countingCache, new IndexProgress() );

      service.start();
      service.requestRefresh().get( 30, TimeUnit.SECONDS );

      assertThat( service.index().files() ).as( "cached entry reused" ).containsExactly( cachedModel );
      assertThat( stores ).as( "unchanged index is not stored" ).hasValue( 0 );

      Files.writeString( model, """
         @prefix : <urn:samm:org.example:1.0.0#> .
         :Changed a :Type .
         """ );
      service.requestRefresh().get( 30, TimeUnit.SECONDS );
      assertThat( stores ).as( "changed index is stored" ).hasValue( 1 );
      service.close();
   }

   private ModelIndexCache cache() {
      return new ModelIndexCache( tempDir.resolve( "external.json" ) );
   }
}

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

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.eclipse.esmf.turtle.languageserver.aspect.TestUtil;
import org.eclipse.esmf.turtle.languageserver.turtle.index.IndexProgress;
import org.eclipse.esmf.turtle.languageserver.turtle.index.ModelFileIndex;
import org.eclipse.esmf.turtle.languageserver.turtle.index.ModelFileIndexer;
import org.eclipse.esmf.turtle.languageserver.turtle.index.ModelIndex;
import org.eclipse.esmf.turtle.languageserver.turtle.index.ModelIndexCache;
import org.eclipse.esmf.turtle.languageserver.turtle.index.WorkspaceIndexService;

import org.eclipse.lsp4j.FileChangeType;
import org.eclipse.lsp4j.FileEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

class WorkspaceIndexServiceTest {
   private static final String CONTENT = """
      @prefix : <urn:samm:org.example:1.0.0#> .
      :Element a :Type .
      """;

   @TempDir( cleanup = CleanupMode.NEVER )
   Path tempDir;

   @Test
   void initializeIndexesWorkspaceFilesAndSkipsExcludedDirectories() throws Exception {
      final Path workspace = Files.createDirectories( tempDir.resolve( "workspace" ) );
      final Path model = Files.writeString( workspace.resolve( "Model.ttl" ), CONTENT );
      Files.writeString( Files.createDirectories( workspace.resolve( "target" ) ).resolve( "Copy.ttl" ), CONTENT );

      final ModelIndex index = scan( workspace );

      assertThat( index.files() ).extracting( ModelFileIndex::uri ).containsExactly( model.toUri() );
      assertThat( index.locations( ModelFileIndex.Kind.DEFINITION, "urn:samm:org.example:1.0.0#Element" ) ).hasSize( 1 );
   }

   @Test
   void cachedIndexIsReusedAndStaleFilesAreDropped() throws Exception {
      final Path workspace = Files.createDirectories( tempDir.resolve( "workspace" ) );
      final Path model = Files.writeString( workspace.resolve( "Model.ttl" ), CONTENT );
      final Path removed = Files.writeString( workspace.resolve( "Removed.ttl" ), CONTENT );
      scan( workspace );
      Files.delete( removed );

      assertThat( scan( workspace ).files() ).extracting( ModelFileIndex::uri ).containsExactly( model.toUri() );
   }

   @Test
   void openingDocumentDuringDiskScanPreservesUnsavedContentUntilClose() throws Exception {
      final Path model = Files.writeString( tempDir.resolve( "Model.ttl" ), CONTENT );
      final CompletableFuture<Void> diskRead = new CompletableFuture<>();
      final CompletableFuture<Void> resume = new CompletableFuture<>();
      final ModelFileIndexer indexer = new ModelFileIndexer() {
         @Override
         public ModelFileIndex index( final URI uri, final String content ) {
            diskRead.complete( null );
            resume.orTimeout( 10, TimeUnit.SECONDS ).join();
            return super.index( uri, content );
         }
      };
      final String edited = CONTENT.replace( "Element", "Unsaved" );
      try ( final WorkspaceIndexService service = new WorkspaceIndexService( name -> new ModelIndexCache( tempDir.resolve( name ) ),
            new IndexProgress(), indexer ) ) {
         service.initialize( List.of( tempDir ) );
         try {
            diskRead.get( 10, TimeUnit.SECONDS );
            service.update( TestUtil.parsedDocument( model.toString(), edited ) );
         } finally {
            resume.complete( null );
         }
         service.rebuild().get( 10, TimeUnit.SECONDS );
         assertThat( service.index().get( model.toUri() ).orElseThrow().contentHash() ).isEqualTo( ModelFileIndex.contentHash( edited ) );

         service.didClose( model.toUri() );
         service.rebuild().get( 10, TimeUnit.SECONDS );
         assertThat( service.index().get( model.toUri() ).orElseThrow().contentHash() ).isEqualTo( ModelFileIndex.contentHash( CONTENT ) );
      }
   }

   @Test
   void watchedFileChangesUpdateTheIndex() throws Exception {
      final Path workspace = Files.createDirectories( tempDir.resolve( "workspace" ) );
      final Path model = Files.writeString( workspace.resolve( "Model.ttl" ), CONTENT );
      final WorkspaceIndexService service = service();
      try ( service ) {
         service.initialize( List.of( workspace ) ).get( 10, TimeUnit.SECONDS );

         Files.delete( model );
         service.didChangeWatchedFiles( List.of( new FileEvent( model.toUri().toString(), FileChangeType.Deleted ) ) );
      }

      assertThat( service.index().files() ).isEmpty();
   }

   @Test
   void watchedChangesInExcludedDirectoriesAreIgnored() throws Exception {
      final Path workspace = Files.createDirectories( tempDir.resolve( "workspace" ) );
      final WorkspaceIndexService service = service();
      try ( service ) {
         service.initialize( List.of( workspace ) ).get( 10, TimeUnit.SECONDS );
         final Path copy =
               Files.writeString( Files.createDirectories( workspace.resolve( "target/classes" ) ).resolve( "Copy.ttl" ), CONTENT );

         service.didChangeWatchedFiles( List.of(
               new FileEvent( workspace.resolve( "target" ).toUri().toString(), FileChangeType.Created ),
               new FileEvent( copy.toUri().toString(), FileChangeType.Created ) ) );
      }

      assertThat( service.index().files() ).isEmpty();
   }

   @Test
   void watchedFolderChangesUpdateTheModelFilesBelow() throws Exception {
      final Path workspace = Files.createDirectories( tempDir.resolve( "workspace" ) );
      final Path oldFolder = Files.createDirectories( workspace.resolve( "old/1.0.0" ) );
      Files.writeString( oldFolder.resolve( "Model.ttl" ), CONTENT );
      final WorkspaceIndexService service = service();
      final Path newFolder;
      try ( service ) {
         service.initialize( List.of( workspace ) ).get( 10, TimeUnit.SECONDS );

         newFolder = Files.move( workspace.resolve( "old" ), workspace.resolve( "new" ) );
         service.didChangeWatchedFiles( List.of(
               new FileEvent( workspace.resolve( "old" ).toUri().toString(), FileChangeType.Deleted ),
               new FileEvent( newFolder.toUri().toString(), FileChangeType.Created ) ) );
      }

      assertThat( service.index().files() ).extracting( ModelFileIndex::uri )
            .containsExactly( newFolder.resolve( "1.0.0/Model.ttl" ).toUri() );
   }

   @Test
   void rebuildDoesNotReuseCachedEntries() throws Exception {
      final Path workspace = Files.createDirectories( tempDir.resolve( "workspace" ) );
      Files.writeString( workspace.resolve( "Model.ttl" ), CONTENT );
      scan( workspace );
      try ( final Stream<Path> files = Files.list( tempDir ) ) {
         final Path cacheFile = files.filter( file -> file.getFileName().toString().startsWith( "workspace-" ) ).findFirst().orElseThrow();
         final String cachedContent = Files.readString( cacheFile );
         assertThat( cachedContent ).contains( "#Element" );
         Files.writeString( cacheFile, cachedContent.replace( "#Element", "#Tampered" ) );
      }
      final WorkspaceIndexService service = service();
      try ( service ) {
         service.initialize( List.of( workspace ) ).get( 10, TimeUnit.SECONDS );

         assertThat( service.rebuild().get( 10, TimeUnit.SECONDS ) ).isEqualTo( 1 );
      }

      assertThat( service.index().locations( ModelFileIndex.Kind.DEFINITION, "urn:samm:org.example:1.0.0#Tampered" ) ).isEmpty();
      assertThat( service.index().locations( ModelFileIndex.Kind.DEFINITION, "urn:samm:org.example:1.0.0#Element" ) ).hasSize( 1 );
   }

   private ModelIndex scan( final Path workspace ) {
      final WorkspaceIndexService service = service();
      service.initialize( List.of( workspace ) );
      service.close();
      return service.index();
   }

   private WorkspaceIndexService service() {
      return new WorkspaceIndexService( name -> new ModelIndexCache( tempDir.resolve( name ) ), new IndexProgress(),
            new ModelFileIndexer() );
   }
}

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

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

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
   void watchedFileChangesUpdateTheIndex() throws Exception {
      final Path workspace = Files.createDirectories( tempDir.resolve( "workspace" ) );
      final Path model = Files.writeString( workspace.resolve( "Model.ttl" ), CONTENT );
      final WorkspaceIndexService service = new WorkspaceIndexService( name -> new ModelIndexCache( tempDir.resolve( name ) ) );
      service.initialize( List.of( workspace ) );

      Files.delete( model );
      service.didChangeWatchedFiles( List.of( new FileEvent( model.toUri().toString(), FileChangeType.Deleted ) ) );
      service.close();

      assertThat( service.index().files() ).isEmpty();
   }

   @Test
   void watchedChangesInExcludedDirectoriesAreIgnored() throws Exception {
      final Path workspace = Files.createDirectories( tempDir.resolve( "workspace" ) );
      final WorkspaceIndexService service = new WorkspaceIndexService( name -> new ModelIndexCache( tempDir.resolve( name ) ) );
      service.initialize( List.of( workspace ) );
      final Path copy = Files.writeString( Files.createDirectories( workspace.resolve( "target/classes" ) ).resolve( "Copy.ttl" ), CONTENT );

      service.didChangeWatchedFiles( List.of(
            new FileEvent( workspace.resolve( "target" ).toUri().toString(), FileChangeType.Created ),
            new FileEvent( copy.toUri().toString(), FileChangeType.Created ) ) );
      service.close();

      assertThat( service.index().files() ).isEmpty();
   }

   @Test
   void watchedFolderChangesUpdateTheModelFilesBelow() throws Exception {
      final Path workspace = Files.createDirectories( tempDir.resolve( "workspace" ) );
      final Path oldFolder = Files.createDirectories( workspace.resolve( "old/1.0.0" ) );
      Files.writeString( oldFolder.resolve( "Model.ttl" ), CONTENT );
      final WorkspaceIndexService service = new WorkspaceIndexService( name -> new ModelIndexCache( tempDir.resolve( name ) ) );
      service.initialize( List.of( workspace ) );

      final Path newFolder = Files.move( workspace.resolve( "old" ), workspace.resolve( "new" ) );
      service.didChangeWatchedFiles( List.of(
            new FileEvent( workspace.resolve( "old" ).toUri().toString(), FileChangeType.Deleted ),
            new FileEvent( newFolder.toUri().toString(), FileChangeType.Created ) ) );
      service.close();

      assertThat( service.index().files() ).extracting( ModelFileIndex::uri )
            .containsExactly( newFolder.resolve( "1.0.0/Model.ttl" ).toUri() );
   }

   private ModelIndex scan( final Path workspace ) {
      final WorkspaceIndexService service = new WorkspaceIndexService( name -> new ModelIndexCache( tempDir.resolve( name ) ) );
      service.initialize( List.of( workspace ) );
      service.close();
      return service.index();
   }
}

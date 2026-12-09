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

package org.eclipse.esmf.turtle.languageserver.aspect.navigation;

import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.eclipse.esmf.turtle.languageserver.turtle.index.ExternalIndexService;
import org.eclipse.esmf.turtle.languageserver.turtle.index.ModelFileIndex;
import org.eclipse.esmf.turtle.languageserver.turtle.index.WorkspaceIndexService;

import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.Position;

public class AspectNavigationService {
   private static final Set<ModelFileIndex.Kind> PREFIX_KINDS =
         Set.of( ModelFileIndex.Kind.PREFIX_DECLARATION, ModelFileIndex.Kind.PREFIX_REFERENCE );

   private final WorkspaceIndexService workspaceIndexService;
   private final ExternalIndexService externalIndexService;

   public AspectNavigationService( final WorkspaceIndexService workspaceIndexService,
         final ExternalIndexService externalIndexService ) {
      this.workspaceIndexService = workspaceIndexService;
      this.externalIndexService = externalIndexService;
   }

   public List<Location> findDefinitions( final URI uri, final Position position ) {
      return entryAt( uri, position ).map( entry -> PREFIX_KINDS.contains( entry.kind() )
            ? prefixLocations( uri, entry.name(), Set.of( ModelFileIndex.Kind.PREFIX_DECLARATION ) )
            : elementLocations( entry.name(), Set.of( ModelFileIndex.Kind.DEFINITION ) ) ).orElse( List.of() );
   }

   public List<Location> findReferences( final URI uri, final Position position, final boolean includeDeclaration ) {
      return entryAt( uri, position ).map( entry -> PREFIX_KINDS.contains( entry.kind() )
            ? prefixLocations( uri, entry.name(), includeDeclaration ? PREFIX_KINDS : Set.of( ModelFileIndex.Kind.PREFIX_REFERENCE ) )
            : elementLocations( entry.name(), includeDeclaration
                  ? Set.of( ModelFileIndex.Kind.DEFINITION, ModelFileIndex.Kind.REFERENCE )
                  : Set.of( ModelFileIndex.Kind.REFERENCE ) ) )
            .orElse( List.of() );
   }

   private Optional<ModelFileIndex.Entry> entryAt( final URI uri, final Position position ) {
      return fileIndex( uri ).flatMap( fileIndex -> fileIndex.entryAt( position ) );
   }

   private Optional<ModelFileIndex> fileIndex( final URI uri ) {
      return workspaceIndexService.index().get( uri ).or( () -> externalIndexService.index().get( uri ) );
   }

   private List<Location> prefixLocations( final URI uri, final String prefixName, final Set<ModelFileIndex.Kind> kinds ) {
      return fileIndex( uri ).stream()
            .flatMap( fileIndex -> kinds.stream().flatMap( kind -> fileIndex.entries( kind, prefixName ) )
                  .map( entry -> new Location( fileIndex.uri().toString(), entry.toRange() ) ) )
            .toList();
   }

   private List<Location> elementLocations( final String iri, final Set<ModelFileIndex.Kind> kinds ) {
      return Stream.of( workspaceIndexService.index(), externalIndexService.index() )
            .flatMap( index -> kinds.stream().flatMap( kind -> index.locations( kind, iri ) ) )
            .distinct()
            .toList();
   }
}

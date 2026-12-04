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
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.esmf.turtle.languageserver.common.uri.DocumentUriResolver;

import org.eclipse.lsp4j.Location;

/**
 * A thread-safe collection of {@link ModelFileIndex}es, keyed by their normalized URI.
 */
public class ModelIndex {
   private final Map<URI, ModelFileIndex> files = new ConcurrentHashMap<>();

   public void put( final ModelFileIndex fileIndex ) {
      files.put( fileIndex.uri(), fileIndex );
   }

   public void putAll( final Collection<ModelFileIndex> fileIndexes ) {
      fileIndexes.forEach( this::put );
   }

   public Optional<ModelFileIndex> get( final URI uri ) {
      return Optional.ofNullable( files.get( DocumentUriResolver.normalize( uri ) ) );
   }

   public void remove( final URI uri ) {
      files.remove( DocumentUriResolver.normalize( uri ) );
   }

   /**
    * @return whether any file was removed
    */
   public boolean retain( final Set<URI> uris ) {
      final Set<URI> normalizedUris = uris.stream().map( DocumentUriResolver::normalize ).collect( Collectors.toSet() );
      return files.keySet().retainAll( normalizedUris );
   }

   public List<ModelFileIndex> files() {
      return List.copyOf( files.values() );
   }

   public Stream<Location> locations( final ModelFileIndex.Kind kind, final String name ) {
      return files.values().stream().flatMap( file -> file.entries( kind, name )
            .map( entry -> new Location( file.uri().toString(), entry.range() ) ) );
   }
}

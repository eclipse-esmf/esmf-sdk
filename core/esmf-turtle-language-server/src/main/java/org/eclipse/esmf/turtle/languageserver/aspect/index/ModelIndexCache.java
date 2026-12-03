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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.List;

import net.harawata.appdirs.AppDirsFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Persists {@link ModelFileIndex}es as JSON in the ESMF user cache directory, so that unchanged files (identified by
 * their content hash) do not need to be indexed again after a restart.
 */
public class ModelIndexCache {
   private static final Logger LOG = LoggerFactory.getLogger( ModelIndexCache.class );
   private static final Path CACHE_DIR = Path.of( AppDirsFactory.getInstance().getUserCacheDir( "esmf", "1", "esmf" ) )
         .resolve( "modelIndex" );
   private static final ObjectMapper MAPPER = new ObjectMapper();
   private static final TypeReference<List<ModelFileIndex>> FILE_INDEXES = new TypeReference<>() {};

   private final Path cacheFile;

   public ModelIndexCache( final String name ) {
      this( CACHE_DIR.resolve( name + ".json" ) );
   }

   ModelIndexCache( final Path cacheFile ) {
      this.cacheFile = cacheFile;
   }

   public List<ModelFileIndex> load() {
      if ( !Files.exists( cacheFile ) ) {
         return List.of();
      }
      try {
         return MAPPER.readValue( cacheFile.toFile(), FILE_INDEXES );
      } catch ( final JacksonException exception ) {
         LOG.warn( "[model-index-cache] ignoring unreadable index cache {}: {}", cacheFile, exception.getMessage() );
         return List.of();
      }
   }

   public synchronized void clear() {
      try {
         Files.deleteIfExists( cacheFile );
      } catch ( final IOException exception ) {
         LOG.warn( "[model-index-cache] could not delete index cache {}: {}", cacheFile, exception.getMessage() );
      }
   }

   public synchronized void store( final Collection<ModelFileIndex> fileIndexes ) {
      try {
         Files.createDirectories( cacheFile.getParent() );
         final Path temporaryFile = cacheFile.resolveSibling( cacheFile.getFileName() + ".tmp" );
         MAPPER.writeValue( temporaryFile.toFile(), fileIndexes );
         Files.move( temporaryFile, cacheFile, StandardCopyOption.REPLACE_EXISTING );
      } catch ( final IOException | JacksonException exception ) {
         LOG.warn( "[model-index-cache] could not write index cache {}: {}", cacheFile, exception.getMessage() );
      }
   }
}

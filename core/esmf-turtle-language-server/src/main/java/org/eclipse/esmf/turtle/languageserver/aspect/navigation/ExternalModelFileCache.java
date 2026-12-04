/*
 * Copyright (c) 2026 Robert Bosch Manufacturing Solutions GmbH, Germany. All rights reserved.
 */

package org.eclipse.esmf.turtle.languageserver.aspect.navigation;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.esmf.aspectmodel.resolver.exceptions.ModelResolutionException;
import org.eclipse.esmf.turtle.languageserver.common.uri.DocumentUriResolver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.harawata.appdirs.AppDirsFactory;

public final class ExternalModelFileCache {
   private static final Logger LOG = LoggerFactory.getLogger( ExternalModelFileCache.class );

   private static final Path CACHE_DIR = Path.of( AppDirsFactory.getInstance().getUserCacheDir( "esmf", "1", "esmf" ) )
         .resolve( "modelCache" );
   private static final Map<String, Integer> MATERIALIZED_CONTENT_HASHES = new ConcurrentHashMap<>();

   private ExternalModelFileCache() {}

   // Writes the content to the cache file with the given name, unless it was already materialized with
   // the same content.
   public static Path materialize( final String uniqueName, final String content ) {
      final Path target = CACHE_DIR.resolve( uniqueName );
      MATERIALIZED_CONTENT_HASHES.compute( uniqueName, ( key, contentHash ) -> {
         if ( contentHash != null && contentHash == content.hashCode() && Files.exists( target ) ) {
            return contentHash;
         }
         ensureCacheDirExists();
         try {
            Files.writeString( target, content );
            LOG.debug( "[model-file-cache] materialized {} to {}", key, target );
         } catch ( final IOException exception ) {
            throw new ModelResolutionException( "Could not materialize model file " + key, exception );
         }
         return content.hashCode();
      } );
      return target;
   }

   public static boolean isCachedModelUri( final URI uri ) {
      return DocumentUriResolver.localFilePath( uri )
            .map( Path::getParent )
            .map( parent -> parent.toAbsolutePath().equals( CACHE_DIR.toAbsolutePath() ) )
            .orElse( false );
   }

   private static void ensureCacheDirExists() {
      if ( !Files.exists( CACHE_DIR ) ) {
         try {
            Files.createDirectories( CACHE_DIR );
         } catch ( final IOException exception ) {
            throw new ModelResolutionException( "Unable to create model cache directory at " + CACHE_DIR, exception );
         }
      }
   }
}

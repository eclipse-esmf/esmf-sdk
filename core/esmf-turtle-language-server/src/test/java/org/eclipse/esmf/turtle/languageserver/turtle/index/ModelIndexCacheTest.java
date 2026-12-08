/*
 * Copyright (c) 2026 Robert Bosch Manufacturing Solutions GmbH, Germany. All rights reserved.
 */

package org.eclipse.esmf.turtle.languageserver.turtle.index;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.eclipse.esmf.turtle.languageserver.turtle.index.ModelFileIndex;
import org.eclipse.esmf.turtle.languageserver.turtle.index.ModelIndexCache;

import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

class ModelIndexCacheTest {
   @TempDir( cleanup = CleanupMode.NEVER )
   Path tempDir;

   @Test
   void storedIndexesCanBeLoaded() {
      final ModelIndexCache cache = new ModelIndexCache( tempDir.resolve( "test.json" ) );
      final ModelFileIndex fileIndex = new ModelFileIndex( URI.create( "urn:test" ), "hash", List.of(
            new ModelFileIndex.Entry( ModelFileIndex.Kind.DEFINITION, "urn:test#Element",
                  new Range( new Position( 1, 2 ), new Position( 1, 9 ) ) ) ) );

      cache.store( List.of( fileIndex ) );

      assertThat( cache.load() ).containsExactly( fileIndex );
   }

   @Test
   void unreadableCacheIsIgnored() throws Exception {
      final Path cacheFile = Files.writeString( tempDir.resolve( "broken.json" ), "{" );

      assertThat( new ModelIndexCache( cacheFile ).load() ).isEmpty();
   }

   @Test
   void unversionedCacheIsIgnored() throws Exception {
      final Path cacheFile = Files.writeString( tempDir.resolve( "legacy.json" ),
            "[{\"uri\":\"urn:test\",\"contentHash\":\"hash\",\"entries\":[]}]" );

      assertThat( new ModelIndexCache( cacheFile ).load() ).isEmpty();
   }

   @Test
   void cacheWithOtherFormatVersionIsIgnored() throws Exception {
      final Path cacheFile = Files.writeString( tempDir.resolve( "outdated.json" ),
            "{\"version\":" + ( ModelIndexCache.FORMAT_VERSION + 1 )
                  + ",\"files\":[{\"uri\":\"urn:test\",\"contentHash\":\"hash\",\"entries\":[]}]}" );

      assertThat( new ModelIndexCache( cacheFile ).load() ).isEmpty();
   }
}

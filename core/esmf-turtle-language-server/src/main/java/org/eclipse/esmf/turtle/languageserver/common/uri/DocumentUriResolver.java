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

package org.eclipse.esmf.turtle.languageserver.common.uri;

import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class DocumentUriResolver {
   private static final Logger LOG = LoggerFactory.getLogger( DocumentUriResolver.class );

   private DocumentUriResolver() {}

   public static Path toPath( final String uri ) {
      if ( uri == null || !uri.startsWith( "file:" ) ) {
         return null;
      }

      return Paths.get( URI.create( uri ) );
   }

   public static Optional<Path> localFilePath( final URI uri ) {
      if ( uri == null || !"file".equalsIgnoreCase( uri.getScheme() ) ) {
         return Optional.empty();
      }

      try {
         return Optional.of( Path.of( uri ) );
      } catch ( final IllegalArgumentException exception ) {
         LOG.debug( "Document URI has no local file path: {}", exception.getMessage() );
         return Optional.empty();
      }
   }
}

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

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.eclipse.esmf.aspectmodel.Location;
import org.eclipse.esmf.aspectmodel.resolver.github.DocumentUriResolver;
import org.eclipse.esmf.turtle.languageserver.lsp.Util;

import com.google.common.hash.Hashing;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;

/**
 * The index of a single model file: the element definitions and references (by full IRI) as well as
 * the file-local prefix declarations and usages (by prefix name).
 *
 * @param uri the (normalized) location of the file
 * @param contentHash the hash of the indexed content, see {@link #contentHash(String)}
 * @param entries the index entries
 */
public record ModelFileIndex(
      URI uri, String contentHash, List<Entry> entries
) {
   public enum Kind {
      DEFINITION,
      REFERENCE,
      PREFIX_DECLARATION,
      PREFIX_REFERENCE
   }

   /**
    * @param kind the kind of entry
    * @param name the full element IRI, or the prefix name for prefix entries
    * @param location the location of the entry in the file
    */
   public record Entry(
         Kind kind, String name, Location location
   ) {
      boolean contains( final Position position ) {
         return compare( location.fromLine(), location.fromColumn(), position.getLine(), position.getCharacter() ) <= 0
               && compare( position.getLine(), position.getCharacter(), location.toLine(), location.toColumn() ) < 0;
      }

      public Range toRange() {
         return Util.toRange( location );
      }

      private static int compare( final int leftLine, final int leftColumn, final int rightLine, final int rightColumn ) {
         return leftLine == rightLine
               ? Integer.compare( leftColumn, rightColumn )
               : Integer.compare( leftLine, rightLine );
      }
   }

   public ModelFileIndex {
      uri = DocumentUriResolver.normalize( uri );
      entries = List.copyOf( entries );
   }

   public Optional<Entry> entryAt( final Position position ) {
      return entries.stream().filter( entry -> entry.contains( position ) ).findFirst();
   }

   public Stream<Entry> entries( final Kind kind, final String name ) {
      return entries.stream().filter( entry -> entry.kind() == kind && entry.name().equals( name ) );
   }

   public static String contentHash( final String content ) {
      return Hashing.sha256().hashString( content, StandardCharsets.UTF_8 ).toString();
   }
}

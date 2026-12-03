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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import org.eclipse.esmf.aspectmodel.Location;
import org.eclipse.esmf.treesitterturtle.ParserTokenType;
import org.eclipse.esmf.treesitterturtle.TurtleSyntaxTree;
import org.eclipse.esmf.turtle.languageserver.lsp.text.Document;
import org.eclipse.esmf.turtle.languageserver.lsp.text.ParsedDocument;
import org.eclipse.esmf.turtle.languageserver.lsp.text.TreeSitterTurtleParserService;
import org.eclipse.esmf.turtle.languageserver.turtle.TurtleService;

/**
 * Creates the {@link ModelFileIndex} of a model file. Subjects of triples are indexed as definitions, all other
 * IRIs (prefixed names or IRI references) as references.
 */
public class ModelFileIndexer extends TurtleService implements AutoCloseable {
   private final TreeSitterTurtleParserService parserService = new TreeSitterTurtleParserService();

   public ModelFileIndex index( final URI uri, final String content ) {
      final Document document = new Document( uri, content );
      try {
         return parserService.withParsedDocument( document, this::index );
      } finally {
         parserService.remove( document );
      }
   }

   public ModelFileIndex index( final ParsedDocument parsedDocument ) {
      final TurtleSyntaxTree tree = parsedDocument.turtleSyntaxTree();
      final String content = tree.content();
      final Source source = Source.of( content );
      final List<ModelFileIndex.Entry> entries = new ArrayList<>();
      final Map<String, String> prefixes = new HashMap<>();
      tree.nodes().filter( node -> ParserTokenType.PREFIX_ID.equals( node.type() ) ).forEach( prefixId -> {
         final Optional<TurtleSyntaxTree.Node> namespace = prefixId.childWithType( ParserTokenType.NAMESPACE );
         final Optional<TurtleSyntaxTree.Node> iri = prefixId.childWithType( ParserTokenType.IRI_REFERENCE );
         if ( namespace.isPresent() && iri.isPresent() ) {
            final String prefixName = prefixName( namespace.get(), source );
            prefixes.putIfAbsent( prefixName, stripAngleBrackets( source.text( iri.get() ) ) );
            entries.add( entry( ModelFileIndex.Kind.PREFIX_DECLARATION, prefixName, prefixNode( namespace.get() ) ) );
         }
      } );
      tree.rootNode().children().stream()
            .filter( node -> !ParserTokenType.DIRECTIVE.equals( node.type() ) )
            .forEach( node -> indexTerms( node, false, source, prefixes, entries ) );
      return new ModelFileIndex( parsedDocument.getUri(), ModelFileIndex.contentHash( content ), entries );
   }

   private void indexTerms( final TurtleSyntaxTree.Node node, final boolean isSubject, final Source source,
         final Map<String, String> prefixes, final List<ModelFileIndex.Entry> entries ) {
      final ModelFileIndex.Kind kind = isSubject ? ModelFileIndex.Kind.DEFINITION : ModelFileIndex.Kind.REFERENCE;
      switch ( node.type() ) {
         case ParserTokenType.IRI_REFERENCE -> entries.add( entry( kind, stripAngleBrackets( source.text( node ) ), node ) );
         case ParserTokenType.PREFIXED_NAME -> node.childWithType( ParserTokenType.NAMESPACE ).ifPresent( namespace -> {
            final String prefixName = prefixName( namespace, source );
            entries.add( entry( ModelFileIndex.Kind.PREFIX_REFERENCE, prefixName, prefixNode( namespace ) ) );
            node.children().stream()
                  .filter( child -> child.isToken() && ParserTokenType.PN_LOCAL.equals( child.type() ) )
                  .findFirst()
                  .filter( localName -> prefixes.containsKey( prefixName ) )
                  .ifPresent( localName -> entries.add( entry( kind, prefixes.get( prefixName ) + source.text( localName ), localName ) ) );
         } );
         default -> node.children().forEach( child ->
               indexTerms( child, ParserTokenType.SUBJECT.equals( node.type() ), source, prefixes, entries ) );
      }
   }

   /**
    * The {@code pn_prefix} token of a namespace, or the namespace itself for the default prefix ({@code :}).
    */
   private TurtleSyntaxTree.Node prefixNode( final TurtleSyntaxTree.Node namespace ) {
      return namespace.children().stream()
            .filter( child -> child.isToken() && ParserTokenType.PN_PREFIX.equals( child.type() ) )
            .findFirst()
            .orElse( namespace );
   }

   private String prefixName( final TurtleSyntaxTree.Node namespace, final Source source ) {
      final TurtleSyntaxTree.Node prefix = prefixNode( namespace );
      return prefix == namespace ? "" : source.text( prefix );
   }

   private ModelFileIndex.Entry entry( final ModelFileIndex.Kind kind, final String name, final TurtleSyntaxTree.Node node ) {
      return new ModelFileIndex.Entry( kind, name, getRangeForLsp( node ) );
   }

   private static String stripAngleBrackets( final String iri ) {
      return iri.startsWith( "<" ) && iri.endsWith( ">" ) ? iri.substring( 1, iri.length() - 1 ) : iri;
   }

   @Override
   public void close() {
      parserService.close();
   }

   /**
    * Token text lookup by UTF-8 byte position (as reported by Tree-sitter); {@link TurtleSyntaxTree.Node#content()} encodes
    * the whole document for each token, which is too slow for large files like the units catalog.
    */
   private record Source( byte[] bytes, int[] lineOffsets ) {
      static Source of( final String content ) {
         final byte[] bytes = content.getBytes( StandardCharsets.UTF_8 );
         return new Source( bytes, IntStream.concat( IntStream.of( 0 ),
               IntStream.range( 0, bytes.length ).filter( index -> bytes[index] == '\n' ).map( index -> index + 1 ) ).toArray() );
      }

      String text( final TurtleSyntaxTree.Node node ) {
         final Location location = node.location();
         final int from = lineOffsets[location.fromLine()] + location.fromColumn();
         return new String( bytes, from, lineOffsets[location.toLine()] + location.toColumn() - from, StandardCharsets.UTF_8 );
      }
   }
}

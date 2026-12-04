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

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;

import org.eclipse.esmf.turtle.languageserver.aspect.TestUtil;
import org.eclipse.esmf.turtle.languageserver.aspect.index.ExternalIndexService;
import org.eclipse.esmf.turtle.languageserver.aspect.index.IndexProgress;
import org.eclipse.esmf.turtle.languageserver.aspect.index.WorkspaceIndexService;
import org.eclipse.esmf.turtle.languageserver.lsp.ResolutionStrategyService;
import org.eclipse.esmf.turtle.languageserver.lsp.text.ParsedDocument;

import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.Position;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AspectNavigationServiceTest {
   private static final String MODEL = """
         @prefix ex: <urn:samm:org.example:1.0.0#> .

         ex:MyClass ex:property ex:object .
         ex:Other ex:property ex:MyClass .
         """;

   private final WorkspaceIndexService workspaceIndexService = new WorkspaceIndexService( new IndexProgress() );
   private final ExternalIndexService externalIndexService = new ExternalIndexService( new ResolutionStrategyService(), new IndexProgress() );
   private final AspectNavigationService service = new AspectNavigationService( workspaceIndexService, externalIndexService );

   @AfterEach
   void close() {
      workspaceIndexService.close();
      externalIndexService.close();
   }

   @Test
   void prefixResolvesToItsDeclaration() {
      final URI uri = open( "Model.ttl", MODEL );

      assertThat( service.findDefinitions( uri, new Position( 2, 1 ) ) ).singleElement()
            .satisfies( location -> assertThat( location.getRange().getStart() ).isEqualTo( new Position( 0, 8 ) ) );
   }

   @Test
   void defaultPrefixEndsWhereTheElementNameStarts() {
      final URI uri = open( "Model.ttl", """
         @prefix : <urn:samm:org.example:1.0.0#> .
         :Element a :Type .
         :Other a :Element .
         """ );

      assertThat( service.findDefinitions( uri, new Position( 2, 9 ) ) ).extracting( location -> location.getRange().getStart() )
            .containsExactly( new Position( 0, 8 ) );
      assertThat( service.findDefinitions( uri, new Position( 2, 10 ) ) ).extracting( location -> location.getRange().getStart() )
            .containsExactly( new Position( 1, 1 ) );
      assertThat( service.findReferences( uri, new Position( 1, 1 ), false ) ).extracting( location -> location.getRange().getStart() )
            .containsExactly( new Position( 2, 10 ) );
   }

   @Test
   void elementResolvesToItsDefinition() {
      final URI uri = open( "Model.ttl", MODEL );

      assertThat( service.findDefinitions( uri, new Position( 3, 25 ) ) ).singleElement()
            .satisfies( location -> assertThat( location.getRange().getStart() ).isEqualTo( new Position( 2, 3 ) ) );
   }

   @Test
   void elementWithoutDefinitionResolvesToNothing() {
      final URI uri = open( "Model.ttl", MODEL );

      assertThat( service.findDefinitions( uri, new Position( 2, 27 ) ) ).isEmpty();
   }

   @Test
   void elementAfterNonAsciiTextResolvesToItsDefinition() {
      final URI uri = open( "Model.ttl", MODEL + "ex:Unit ex:symbol \"µ°\" ; ex:property ex:MyClass .\n" );

      assertThat( service.findDefinitions( uri, new Position( 4, 43 ) ) ).singleElement()
            .satisfies( location -> assertThat( location.getRange().getStart() ).isEqualTo( new Position( 2, 3 ) ) );
   }

   @Test
   void elementResolvesAcrossFiles() {
      open( "Definition.ttl", "@prefix ext: <urn:samm:org.example:1.0.0#> .\next:Shared ext:p ext:o .\n" );
      final URI uri = open( "Usage.ttl", "@prefix ex: <urn:samm:org.example:1.0.0#> .\nex:Usage ex:p ex:Shared .\n" );

      assertThat( service.findDefinitions( uri, new Position( 1, 18 ) ) ).singleElement()
            .satisfies( location -> assertThat( location.getUri() ).endsWith( "Definition.ttl" ) );
   }

   @Test
   void referencesOptionallyIncludeTheDeclaration() {
      final URI uri = open( "Model.ttl", MODEL );
      final Position myClass = new Position( 2, 4 );

      assertThat( service.findReferences( uri, myClass, true ) ).extracting( location -> location.getRange().getStart() )
            .containsExactlyInAnyOrder( new Position( 2, 3 ), new Position( 3, 24 ) );
      assertThat( service.findReferences( uri, myClass, false ) ).extracting( Location::getRange )
            .extracting( range -> range.getStart().getLine() ).containsExactly( 3 );
      assertThat( service.findReferences( uri, new Position( 0, 9 ), false ) ).hasSize( 6 );
   }

   private URI open( final String fileName, final String content ) {
      final ParsedDocument parsedDocument = TestUtil.parsedDocument( fileName, content );
      workspaceIndexService.update( parsedDocument );
      return parsedDocument.getUri();
   }
}

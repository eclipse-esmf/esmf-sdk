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

package org.eclipse.esmf.aspectmodel.validation.services;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.vocabulary.RDF;

import org.eclipse.esmf.aspectmodel.VersionInfo;
import org.eclipse.esmf.aspectmodel.Violation;
import org.eclipse.esmf.aspectmodel.ViolationCode;
import org.eclipse.esmf.aspectmodel.ViolationReport;
import org.eclipse.esmf.aspectmodel.loader.TokenBasedElementFocussedViolation;
import org.eclipse.esmf.aspectmodel.validation.RdfBasedValidator;
import org.eclipse.esmf.metamodel.vocabulary.RdfNamespace;
import org.eclipse.esmf.metamodel.vocabulary.SammNs;

/**
 * Checks Aspect Models against the SAMM naming rules and best practices, on the resolved RDF model.
 * <p>
 * Naming convention violations are {@link Violation.Severity#ERROR}. Best practice hints are
 * {@link Violation.Severity#INFO}.
 */
public class BestPracticeValidator implements RdfBasedValidator {

   private static final String NAMING_CONVENTION_DOCS_HREF =
         "https://eclipse-esmf.github.io/samm-specification/%s/modeling-guidelines.html#naming-rules"
               .formatted( VersionInfo.ASPECT_META_MODEL_VERSION );
   private static final String BEST_PRACTICES_DOCS =
         "https://eclipse-esmf.github.io/samm-specification/%s/appendix/best-practices.html"
               .formatted( VersionInfo.ASPECT_META_MODEL_VERSION );

   static final Violation.Code NAMING_CONVENTION_CODE = new ViolationCode( "ERR_NAMING_CONVENTION", NAMING_CONVENTION_DOCS_HREF );
   static final Violation.Code NAMING_BEST_PRACTICES_CODE = new ViolationCode( "INFO_NAMING_BEST_PRACTICES", BEST_PRACTICES_DOCS );

   private static final Pattern UPPERCASE_ACRONYM = Pattern.compile( "\\p{Upper}{2,}" );

   private static final Set<Resource> UPPERCASE_TYPES = Stream.concat(
         Stream.of( SammNs.SAMM.Aspect(), SammNs.SAMM.AbstractEntity(), SammNs.SAMM.Entity(), SammNs.SAMM.Event(),
               SammNs.SAMM.Constraint(), SammNs.SAMM.Characteristic() ),
         SammNs.SAMMC.allResources().stream() )
         .collect( Collectors.toUnmodifiableSet() );

   private static final Set<Resource> LOWERCASE_TYPES = Set.of(
         SammNs.SAMM.Property(), SammNs.SAMM.AbstractProperty(), SammNs.SAMM.Operation() );

   @Override
   public ViolationReport validateModel( final Model model ) {
      // The model also contains the SAMM definitions, which do not follow these naming rules themselves
      final List<Resource> subjects = model.listSubjects().toList().stream()
            .filter( Resource::isURIResource )
            .filter( subject -> SammNs.wellKnownNamespaces()
                  .noneMatch( namespace -> subject.getURI().startsWith( namespace.getNamespace() ) ) )
            .distinct()
            .sorted( Comparator.comparing( Resource::getURI ) )
            .toList();

      final List<Violation> violations = new ArrayList<>();
      for ( final Resource subject : subjects ) {
         final List<Statement> typeStatements = model.listStatements( subject, RDF.type, (RDFNode) null ).toList();
         final List<Resource> types = typeStatements.stream()
               .map( Statement::getObject )
               .filter( RDFNode::isURIResource )
               .map( RDFNode::asResource )
               .toList();
         // Source locations are attached to the individual occurrences of a node, so prefer the one in the
         // element's definition
         final Resource element = typeStatements.stream().map( Statement::getSubject ).findFirst().orElse( subject );
         final String name = localName( element );

         if ( !name.isEmpty() ) {
            namingConvention( element, name, types ).forEach( violations::add );
            acronymCasing( element, name ).forEach( violations::add );
            redundantTypeName( element, name, types ).forEach( violations::add );
         }
         descriptions( model, element ).forEach( violations::add );
      }
      return new ViolationReport( violations );
   }

   /** Types must start uppercase, properties and operations lowercase. */
   private static Stream<Violation> namingConvention( final Resource subject, final String name, final List<Resource> types ) {
      final Stream.Builder<Violation> violations = Stream.builder();
      if ( types.stream().anyMatch( UPPERCASE_TYPES::contains ) && !Character.isUpperCase( name.charAt( 0 ) ) ) {
         violations.add( new BestPracticeViolation( NAMING_CONVENTION_CODE,
               "'%s' should start with an uppercase letter, e.g. '%s'".formatted( name, capitalize( name ) ),
               Violation.Severity.ERROR, subject ) );
      }
      if ( types.stream().anyMatch( LOWERCASE_TYPES::contains ) && !Character.isLowerCase( name.charAt( 0 ) ) ) {
         violations.add( new BestPracticeViolation( NAMING_CONVENTION_CODE,
               "'%s' should start with a lowercase letter, e.g. '%s'".formatted( name, uncapitalize( name ) ),
               Violation.Severity.ERROR, subject ) );
      }
      return violations.build();
   }

   /** All-uppercase acronyms in names should be camel-cased, e.g. URL becomes Url. */
   private static Stream<Violation> acronymCasing( final Resource subject, final String name ) {
      return acronymCasingSuggestion( name )
            .<Violation>map( suggestion -> new BestPracticeViolation( NAMING_BEST_PRACTICES_CODE,
                  "Name '%s' should use camel case for acronyms instead of all-uppercase, e.g. '%s'".formatted( name, suggestion ),
                  Violation.Severity.INFO, subject ) )
            .stream();
   }

   /** A name should not repeat the name of the SAMM type it belongs to. */
   private static Stream<Violation> redundantTypeName( final Resource subject, final String name, final List<Resource> types ) {
      return types.stream()
            .flatMap( type -> sammLocalName( type ).stream() )
            .filter( name::contains )
            .max( Comparator.comparingInt( String::length ) )
            .<Violation>map( typeName -> {
               final int matchIndex = name.indexOf( typeName );
               final String remainder = name.substring( 0, matchIndex ) + name.substring( matchIndex + typeName.length() );
               final String message = remainder.isEmpty()
                     ? "Name '%s' should not simply repeat the meta model element type '%s', choose a more descriptive name"
                           .formatted( name, typeName )
                     : "Name '%s' should not contain the meta model element type '%s', e.g. '%s'"
                           .formatted( name, typeName, remainder );
               return new BestPracticeViolation( NAMING_BEST_PRACTICES_CODE, message, Violation.Severity.INFO, subject );
            } )
            .stream();
   }

   /** Descriptions should end with a period and start with an uppercase letter. */
   private static Stream<Violation> descriptions( final Model model, final Resource subject ) {
      return model.listStatements( subject, SammNs.SAMM.description(), (RDFNode) null ).toList().stream()
            .map( Statement::getObject )
            .filter( RDFNode::isLiteral )
            .sorted( Comparator.comparing( RDFNode::toString ) )
            .flatMap( BestPracticeValidator::descriptionStyle );
   }

   private static Stream<Violation> descriptionStyle( final RDFNode description ) {
      final String content = description.asLiteral().getLexicalForm();
      final Stream.Builder<Violation> violations = Stream.builder();
      if ( !content.isEmpty() && content.charAt( content.length() - 1 ) != '.' ) {
         violations.add( new BestPracticeViolation( NAMING_BEST_PRACTICES_CODE,
               "Description should end with a period", Violation.Severity.INFO, description ) );
      }
      if ( !content.isEmpty() && Character.isLowerCase( content.charAt( 0 ) ) ) {
         violations.add( new BestPracticeViolation( NAMING_BEST_PRACTICES_CODE,
               "Description should start with an uppercase letter", Violation.Severity.INFO, description ) );
      }
      return violations.build();
   }

   /** Returns the name of an element without its namespace, or an empty string if it has none. */
   private static String localName( final Resource element ) {
      // Not using Resource#getLocalName(), because it drops leading characters that are not valid in XML
      // names, e.g. digits
      final String uri = element.getURI();
      final int separatorIndex = uri.lastIndexOf( '#' );
      return separatorIndex < 0 ? "" : uri.substring( separatorIndex + 1 );
   }

   /** Returns the local name of a resource if it belongs to one of the SAMM meta model namespaces. */
   private static Optional<String> sammLocalName( final Resource resource ) {
      return SammNs.sammNamespaces()
            .map( RdfNamespace::getNamespace )
            .filter( resource.getURI()::startsWith )
            .findFirst()
            .map( namespace -> resource.getURI().substring( namespace.length() ) );
   }

   /**
    * Suggests a camel-cased name for all-uppercase acronyms in a name, e.g. "URLValue" becomes
    * "UrlValue".
    * Returns empty if the name does not need changes.
    */
   static Optional<String> acronymCasingSuggestion( final String name ) {
      final Matcher matcher = UPPERCASE_ACRONYM.matcher( name );
      final StringBuilder result = new StringBuilder();
      int lastEnd = 0;
      boolean changed = false;
      while ( matcher.find() ) {
         final String acronym = matcher.group();
         final int acronymEnd = matcher.end();
         final boolean keepLastLetterUppercase = acronymEnd < name.length() && Character.isLowerCase( name.charAt( acronymEnd ) );
         final String replacement = camelCase( acronym, keepLastLetterUppercase );
         changed = changed || !replacement.equals( acronym );
         result.append( name, lastEnd, matcher.start() ).append( replacement );
         lastEnd = acronymEnd;
      }
      if ( !changed ) {
         return Optional.empty();
      }
      return Optional.of( result.append( name.substring( lastEnd ) ).toString() );
   }

   private static String camelCase( final String acronym, final boolean keepLastLetterUppercase ) {
      if ( keepLastLetterUppercase ) {
         return acronym.charAt( 0 )
               + acronym.substring( 1, acronym.length() - 1 ).toLowerCase( Locale.ROOT )
               + acronym.charAt( acronym.length() - 1 );
      }
      return acronym.charAt( 0 ) + acronym.substring( 1 ).toLowerCase( Locale.ROOT );
   }

   private static String capitalize( final String name ) {
      return Character.toUpperCase( name.charAt( 0 ) ) + name.substring( 1 );
   }

   private static String uncapitalize( final String name ) {
      return Character.toLowerCase( name.charAt( 0 ) ) + name.substring( 1 );
   }

   /**
    * A best practice or naming violation.
    *
    * @param code the violation code
    * @param message the message
    * @param severity the severity
    * @param highlight the element name or description the violation refers to, used to determine the
    *        source location
    */
   public record BestPracticeViolation(
         Violation.Code code,
         String message,
         Violation.Severity severity,
         RDFNode highlight
   ) implements TokenBasedElementFocussedViolation {}
}

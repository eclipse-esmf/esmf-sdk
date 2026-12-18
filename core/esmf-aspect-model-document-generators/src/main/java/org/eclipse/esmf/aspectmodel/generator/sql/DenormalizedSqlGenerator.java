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

package org.eclipse.esmf.aspectmodel.generator.sql;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.eclipse.esmf.aspectmodel.generator.GeneratorConstants;
import org.eclipse.esmf.aspectmodel.visitor.AspectVisitor;
import org.eclipse.esmf.metamodel.Aspect;
import org.eclipse.esmf.metamodel.Characteristic;
import org.eclipse.esmf.metamodel.ComplexType;
import org.eclipse.esmf.metamodel.Entity;
import org.eclipse.esmf.metamodel.ModelElement;
import org.eclipse.esmf.metamodel.Property;
import org.eclipse.esmf.metamodel.Type;
import org.eclipse.esmf.metamodel.characteristic.Collection;
import org.eclipse.esmf.metamodel.characteristic.Either;
import org.eclipse.esmf.metamodel.characteristic.Trait;
import org.eclipse.esmf.metamodel.characteristic.impl.DefaultList;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.soabase.recordbuilder.core.RecordBuilder;

/**
 * Dialect-agnostic SQL generator that creates denormalized schemas.
 *
 * @param <U> the SQL dialect-specific configuration type
 * @param <D> the type of the column datatypes
 * @param <C> the column definition type
 * @param <T> the table definition type
 * @param <X> the constraint type
 */
public class DenormalizedSqlGenerator<
      U extends SqlGenerationConfig.DialectSpecificConfig<D, C, X>,
      D extends SqlType,
      C extends SqlColumnDefinition<D, C>,
      T extends SqlTableDefinition<D, C, X>,
      X extends SqlConstraint>
      extends SqlArtifactGeneratorBase<U, D, C, T, X>
      implements AspectVisitor<Stream<C>, DenormalizedSqlGenerator.Context> {
   @RecordBuilder
   public record Context(
         String prefix,
         Property currentProperty,
         boolean forceOptional,
         ModelElement forceDescriptionFromElement,
         Map<Property, Integer> recursionDepth
   ) {
      public Context {
         if ( prefix == null ) {
            prefix = "";
         }
         if ( recursionDepth == null ) {
            recursionDepth = new HashMap<>();
         }
      }

      public DenormalizedSqlGeneratorContextBuilder copy() {
         return DenormalizedSqlGeneratorContextBuilder.builder()
               .prefix( prefix() )
               .currentProperty( currentProperty() )
               .forceOptional( forceOptional() )
               .forceDescriptionFromElement( forceDescriptionFromElement() )
               .recursionDepth( recursionDepth() );
      }
   }

   public DenormalizedSqlGenerator( final U config, final SqlDialect<U, D, C, T, X> sqlDialect ) {
      super( config, sqlDialect );
   }

   @Override
   public Stream<C> visitBase( final ModelElement modelElement, final Context context ) {
      return Stream.empty();
   }

   @Override
   public Stream<C> visitProperty( final Property property, final Context context ) {
      context.recursionDepth().put( property, context.recursionDepth().getOrDefault( property, 0 ) + 1 );
      return property.getCharacteristic().stream().flatMap( characteristic -> {
         final Context newContext = context.copy()
               .prefix( ( context.prefix().isEmpty() ? "" : context.prefix() + LEVEL_DELIMITER ) + columnName( property ) )
               .currentProperty( property )
               .build();
         return characteristic.accept( this, newContext );
      } );
   }

   @Override
   public Stream<C> visitCharacteristic( final Characteristic characteristic, final Context context ) {
      final Property property = context.currentProperty();
      final Type type = characteristic.getDataType().orElseThrow();
      if ( type.isComplexType() ) {
         // Break endless recursion
         if ( context.recursionDepth().getOrDefault( property, 0 ) >= MAX_RECURSION_DEPTH ) {
            return Stream.empty();
         }
         // If the property is optional but points to an Entity with mandatory properties, the columns for
         // those properties still need to be optional (i.e. nullable), so we force optionality here.
         final Context contextForComplexType = property.isOptional()
               ? context.copy().forceOptional( true ).build()
               : context;
         return type.accept( this, contextForComplexType );
      }

      final Optional<String> comment = config.includeColumnComments()
            ? Optional.ofNullable( Optional.ofNullable( context.forceDescriptionFromElement() ).orElse( property )
                  .getDescription( config.commentLanguage() ) )
            : Optional.empty();
      final D sqlType = sqlDialect.sqlType( type.getUrn() );
      final C column = sqlDialect.columnDefinition( context.prefix(), sqlType,
            property.isOptional() || context.forceOptional(), comment );
      return Stream.of( column );
   }

   @Override
   public Stream<C> visitEither( final Either either, final Context context ) {
      final Stream<C> leftResult = either.getLeft().accept( this, context.copy()
            .prefix( context.prefix() + LEVEL_DELIMITER + "left" )
            .forceOptional( true )
            .forceDescriptionFromElement( either.getLeft() )
            .build() );
      final Stream<C> rightResult = either.getRight().accept( this, context.copy()
            .prefix( context.prefix() + LEVEL_DELIMITER + "right" )
            .forceOptional( true )
            .forceDescriptionFromElement( either.getRight() )
            .build() );
      return Stream.concat( leftResult, rightResult );
   }

   @Override
   public Stream<C> visitTrait( final Trait trait, final Context context ) {
      return trait.getBaseCharacteristic().accept( this, context );
   }

   @Override
   public Stream<C> visitCollection( final Collection collection, final Context context ) {
      final Property property = context.currentProperty();
      final Type type = collection.getDataType().orElseThrow();
      final Optional<String> comment = config.includeColumnComments()
            ? Optional.ofNullable( Optional.ofNullable( context.forceDescriptionFromElement() ).orElse( property )
                  .getDescription( config.commentLanguage() ) )
            : Optional.empty();
      return type instanceof final ComplexType complexType
            ? processComplexType( complexType, context, context.prefix(), collection.is( DefaultList.class ), ImmutableSet.of() )
            : Stream.of( sqlDialect.columnDefinition( context.prefix(), sqlDialect.sqlArrayType( sqlDialect.sqlType( type.getUrn() ) ),
                  property.isOptional() || context.forceOptional(), comment ) );
   }

   @Override
   public Stream<C> visitEntity( final Entity entity, final Context context ) {
      return entity.getProperties().stream()
            .filter( property -> !property.isNotInPayload() )
            .flatMap( property -> property.accept( this, context ) );
   }

   private Stream<C> processComplexType( final ComplexType entity, final Context context, final String parentPrefix,
         final boolean isDefaultList, final ImmutableSet<ComplexType> ancestors ) {
      // Complex types can refer back to themselves through collections (e.g. a list of entities with a
      // property pointing to the list).
      // Stop when an entity is reached again on the current path. Visits in other branches are
      // unaffected.
      if ( ancestors.contains( entity ) ) {
         return Stream.empty();
      }
      final ImmutableSet<ComplexType> ancestorsIncludingEntity =
            ImmutableSet.<ComplexType>builder().addAll( ancestors ).add( entity ).build();
      return entity.getAllProperties().stream().flatMap( property -> {
         if ( property.getDataType().isEmpty() || property.isNotInPayload() ) {
            return Stream.empty();
         }

         final Type type = property.getDataType().get();
         String columnPrefix = columnName( property );

         final Stream<C> idColumn;
         if ( parentPrefix.contains( LEVEL_DELIMITER ) ) {
            columnPrefix = parentPrefix + LEVEL_DELIMITER + columnName( property );
            final C column = sqlDialect.columnDefinition( columnPrefix + "_id", sqlDialect.sqlIdColumnType(), false, Optional.empty() );
            idColumn = Stream.of( column );
         } else {
            idColumn = Stream.empty();
         }

         if ( isDefaultList && !parentPrefix.contains( LEVEL_DELIMITER ) ) {
            columnPrefix = parentPrefix + LEVEL_DELIMITER + columnName( property );
         }

         final Stream<C> regularColumns;
         if ( type.isScalar() ) {
            final D columnType = sqlDialect.sqlType( type.getUrn() );
            final Optional<String> comment = config.includeColumnComments()
                  ? Optional.ofNullable( Optional.ofNullable( context.forceDescriptionFromElement() ).orElse( property )
                        .getDescription( config.commentLanguage() ) )
                  : Optional.empty();
            regularColumns = Stream.of( sqlDialect.columnDefinition( columnPrefix, columnType, property.isOptional(), comment ) );
         } else {
            regularColumns = processComplexType( type.as( ComplexType.class ), context, columnPrefix, type.is( DefaultList.class ),
                  ancestorsIncludingEntity );
         }
         return Stream.concat( idColumn, regularColumns );
      } );
   }

   @Override
   public SqlArtifact apply( final Aspect aspect ) {
      final Context context = DenormalizedSqlGeneratorContextBuilder.builder().build();
      final ImmutableList.Builder<C> columnsBuilder = ImmutableList.builder();
      aspect.getProperties().stream()
            .filter( property -> !property.isNotInPayload() )
            .flatMap( property -> property.accept( this, context ) )
            .forEach( columnsBuilder::add );
      final List<C> columns = columnsBuilder.addAll( config.customColumns() ).build();
      final Optional<String> comment = config.includeTableComment()
            ? Optional.ofNullable( aspect.getDescription( config.commentLanguage() ) )
            : Optional.empty();
      final Map<String, SqlValue<? extends D>> tableProperties =
            Map.of( GeneratorConstants.SAMM_EXTENSION, sqlDialect.sqlStringValue( aspect.urn().toString() ) );
      final T tableDefinition = sqlDialect.tableDefinition( tableName( aspect ), columns, comment,
            config.tableConstraints(), tableProperties );
      return new SqlArtifact( aspect.getName() + ".sql", List.of( tableDefinition ), config, sqlDialect );
   }
}

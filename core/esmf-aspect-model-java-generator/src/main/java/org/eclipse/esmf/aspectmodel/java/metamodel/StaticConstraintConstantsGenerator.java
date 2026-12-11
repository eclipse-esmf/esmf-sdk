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

package org.eclipse.esmf.aspectmodel.java.metamodel;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.lang.model.SourceVersion;

import org.eclipse.esmf.aspectmodel.java.AspectModelJavaUtil;
import org.eclipse.esmf.aspectmodel.java.JavaCodeGenerationConfig;
import org.eclipse.esmf.aspectmodel.java.StructuredValuePropertiesDeconstructor;
import org.eclipse.esmf.metamodel.BoundDefinition;
import org.eclipse.esmf.metamodel.Characteristic;
import org.eclipse.esmf.metamodel.ComplexType;
import org.eclipse.esmf.metamodel.Constraint;
import org.eclipse.esmf.metamodel.Property;
import org.eclipse.esmf.metamodel.ScalarValue;
import org.eclipse.esmf.metamodel.StructureElement;
import org.eclipse.esmf.metamodel.characteristic.Collection;
import org.eclipse.esmf.metamodel.characteristic.Either;
import org.eclipse.esmf.metamodel.characteristic.Enumeration;
import org.eclipse.esmf.metamodel.characteristic.Trait;
import org.eclipse.esmf.metamodel.constraint.EncodingConstraint;
import org.eclipse.esmf.metamodel.constraint.FixedPointConstraint;
import org.eclipse.esmf.metamodel.constraint.LanguageConstraint;
import org.eclipse.esmf.metamodel.constraint.LengthConstraint;
import org.eclipse.esmf.metamodel.constraint.LocaleConstraint;
import org.eclipse.esmf.metamodel.constraint.RangeConstraint;
import org.eclipse.esmf.metamodel.constraint.RegularExpressionConstraint;

import org.apache.commons.lang3.StringUtils;

/**
 * Generates nested classes for a static meta class that hold the values of the Constraints of the
 * Properties as compile-time
 * constants. Java annotations only accept constant values, so these constants allow using the
 * Constraints from the Aspect Model in
 * annotations, for example to validate request parameters:
 *
 * <pre>{@code
 * &#64;Pattern( regexp = MetaMyAspect.MyPropertyConstraints.MyRegex.VALUE )
 * }</pre>
 *
 * For every Property with a {@link Trait}, a nested class {@code <PropertyName>Constraints} is
 * generated. It contains one nested
 * class per Constraint: a named Constraint uses its own name, an anonymous Constraint uses the name
 * of its type, for example
 * {@code RegularExpressionConstraint}. When two classes would get the same name, or a name would
 * hide a class that the static meta
 * class uses, a number is added to the name. The Constraints are sorted by name and values first,
 * so the names are stable.
 */
public class StaticConstraintConstantsGenerator {
   private static final String HOLDER_SUFFIX = "Constraints";
   private static final String STRING = "String";

   private record Constant(
         String type, String name, String literal
   ) {
      String declaration() {
         return "public static final " + type + " " + name + " = " + literal + ";";
      }
   }

   private record ConstraintClass(
         String baseName, String description, List<Constant> constants
   ) {
      String sortKey() {
         return baseName + constants.stream().map( Constant::declaration ).collect( Collectors.joining() );
      }
   }

   /**
    * Generates the nested constant classes for all Properties of the given element.
    *
    * @param element the element the static meta class is generated for
    * @param metaClassName the simple name of the static meta class
    * @param config the code generation config
    * @return the Java source of the nested classes, or an empty string if no Property has a supported
    *         Constraint
    */
   public String generate( final StructureElement element, final String metaClassName, final JavaCodeGenerationConfig config ) {
      final List<Property> properties = Stream.concat(
            new StructuredValuePropertiesDeconstructor( element ).getAllProperties().stream(),
            element.getProperties().stream().filter( property -> !property.isAbstract() ) ).toList();

      final Set<String> reservedHolderNames = namesInScope( element, properties, metaClassName, config );
      final StringBuilder result = new StringBuilder();
      for ( final Property property : properties ) {
         final List<ConstraintClass> constraintClasses = constraintClasses( property );
         if ( constraintClasses.isEmpty() ) {
            continue;
         }
         final String holderName = uniqueName( toTypeName( property.getName() ) + HOLDER_SUFFIX, reservedHolderNames );
         reservedHolderNames.add( holderName );

         result.append( "/** Values of the Constraints of Property {@code " ).append( forComment( property.getName() ) )
               .append( "}, usable in annotations. */\n" );
         result.append( "public static final class " ).append( holderName ).append( " {\n" );
         result.append( "private " ).append( holderName ).append( "() {}\n\n" );

         // A nested class must not have the name of an enclosing class. The name String is reserved,
         // because the constants use the type String.
         final Set<String> usedConstraintNames = new HashSet<>( Set.of( metaClassName, holderName, STRING ) );
         for ( final ConstraintClass constraintClass : constraintClasses ) {
            final String className = uniqueName( constraintClass.baseName(), usedConstraintNames );
            usedConstraintNames.add( className );
            result.append( "/** " ).append( constraintClass.description() ).append( " */\n" );
            result.append( "public static final class " ).append( className ).append( " {\n" );
            result.append( "private " ).append( className ).append( "() {}\n\n" );
            constraintClass.constants().forEach( constant -> result.append( constant.declaration() ).append( "\n" ) );
            result.append( "}\n\n" );
         }
         result.append( "}\n\n" );
      }
      return result.toString();
   }

   /**
    * Collects names that a nested class of the static meta class must not use, because it would hide a
    * type that the static meta
    * class refers to: the meta class itself, imported types, the class of the element and its super
    * type, and the classes of the
    * Entities and Enumerations that the Properties use.
    */
   private Set<String> namesInScope( final StructureElement element, final List<Property> properties, final String metaClassName,
         final JavaCodeGenerationConfig config ) {
      final Set<String> names = new HashSet<>();
      names.add( metaClassName );
      names.add( AspectModelJavaUtil.generateClassName( element, config ) );
      config.importTracker().getUsedImports().stream()
            .map( usedImport -> usedImport.substring( usedImport.lastIndexOf( '.' ) + 1 ) )
            .forEach( names::add );
      if ( element instanceof final ComplexType complexType ) {
         complexType.getExtends().ifPresent( superType -> {
            names.add( AspectModelJavaUtil.generateClassName( superType, config ) );
            names.add( "Meta" + AspectModelJavaUtil.generateClassName( superType, config ) );
         } );
      }
      properties.forEach( property -> property.getCharacteristic()
            .ifPresent( characteristic -> collectTypeNames( characteristic, config, names ) ) );
      return names;
   }

   private void collectTypeNames( final Characteristic characteristic, final JavaCodeGenerationConfig config, final Set<String> names ) {
      if ( characteristic instanceof final Trait trait ) {
         collectTypeNames( trait.getBaseCharacteristic(), config, names );
         return;
      }
      if ( characteristic instanceof final Either either ) {
         collectTypeNames( either.getLeft(), config, names );
         collectTypeNames( either.getRight(), config, names );
         return;
      }
      if ( characteristic instanceof final Collection collection ) {
         collection.getElementCharacteristic().ifPresent( elementCharacteristic -> collectTypeNames( elementCharacteristic, config,
               names ) );
      }
      if ( characteristic instanceof Enumeration ) {
         names.add( AspectModelJavaUtil.generateClassName( characteristic, config ) );
      }
      characteristic.getDataType()
            .filter( ComplexType.class::isInstance )
            .ifPresent( type -> names.add( AspectModelJavaUtil.generateClassName( type, config ) ) );
   }

   private List<ConstraintClass> constraintClasses( final Property property ) {
      if ( property.getCharacteristic().isEmpty() || !( property.getCharacteristic().get() instanceof final Trait trait ) ) {
         return List.of();
      }
      final List<ConstraintClass> result = new ArrayList<>();
      for ( final Constraint constraint : trait.getConstraints() ) {
         final List<Constant> constants = constants( constraint );
         final Optional<String> typeName = constraintTypeName( constraint );
         if ( constants.isEmpty() || typeName.isEmpty() ) {
            continue;
         }
         final String baseName = constraint.isAnonymous() ? typeName.get() : toTypeName( constraint.getName() );
         final String description = constraint.isAnonymous()
               ? "Values of an anonymous " + typeName.get() + "."
               : "Values of the " + typeName.get() + " {@code " + forComment( constraint.getName() ) + "}.";
         result.add( new ConstraintClass( baseName, description, constants ) );
      }
      // The order of Constraints in the model is not stable, so sort them to always generate the same
      // names
      result.sort( Comparator.comparing( ConstraintClass::sortKey ) );
      return result;
   }

   private Optional<String> constraintTypeName( final Constraint constraint ) {
      return Stream.of( RegularExpressionConstraint.class, LengthConstraint.class, RangeConstraint.class, FixedPointConstraint.class,
            EncodingConstraint.class, LanguageConstraint.class, LocaleConstraint.class )
            .filter( type -> type.isInstance( constraint ) )
            .map( Class::getSimpleName )
            .findFirst();
   }

   private List<Constant> constants( final Constraint constraint ) {
      final List<Constant> constants = new ArrayList<>();
      if ( constraint instanceof final RegularExpressionConstraint regularExpressionConstraint ) {
         constants.add( stringConstant( "VALUE", regularExpressionConstraint.getValue() ) );
      } else if ( constraint instanceof final LengthConstraint lengthConstraint ) {
         lengthConstraint.getMinValue().ifPresent( value -> constants.add( integerConstant( "MIN_VALUE", value ) ) );
         lengthConstraint.getMaxValue().ifPresent( value -> constants.add( integerConstant( "MAX_VALUE", value ) ) );
      } else if ( constraint instanceof final RangeConstraint rangeConstraint ) {
         rangeConstraint.getMinValue().ifPresent( value -> {
            constants.add( rangeConstant( "MIN_VALUE", value ) );
            constants.add( booleanConstant( "LOWER_BOUND_INCLUSIVE",
                  rangeConstraint.getLowerBoundDefinition() != BoundDefinition.GREATER_THAN ) );
         } );
         rangeConstraint.getMaxValue().ifPresent( value -> {
            constants.add( rangeConstant( "MAX_VALUE", value ) );
            constants.add( booleanConstant( "UPPER_BOUND_INCLUSIVE",
                  rangeConstraint.getUpperBoundDefinition() != BoundDefinition.LESS_THAN ) );
         } );
      } else if ( constraint instanceof final FixedPointConstraint fixedPointConstraint ) {
         constants.add( new Constant( "int", "SCALE", String.valueOf( fixedPointConstraint.getScale() ) ) );
         constants.add( new Constant( "int", "INTEGER", String.valueOf( fixedPointConstraint.getInteger() ) ) );
      } else if ( constraint instanceof final EncodingConstraint encodingConstraint ) {
         constants.add( stringConstant( "VALUE", encodingConstraint.getValue().name() ) );
      } else if ( constraint instanceof final LanguageConstraint languageConstraint ) {
         constants.add( stringConstant( "LANGUAGE_CODE", languageConstraint.getLanguageCode().toLanguageTag() ) );
      } else if ( constraint instanceof final LocaleConstraint localeConstraint ) {
         constants.add( stringConstant( "LOCALE_CODE", localeConstraint.getLocaleCode().toLanguageTag() ) );
      }
      return constants;
   }

   /**
    * Range values keep their Java type when it is a primitive integer type, so they can be used in
    * annotations such as {@code @Min}.
    * All other values, for example decimals, floating point numbers, dates and durations, become
    * Strings, as used by
    * annotations such as {@code @DecimalMin}.
    */
   private Constant rangeConstant( final String name, final ScalarValue scalarValue ) {
      final Object value = scalarValue.getValue();
      if ( value instanceof Integer || value instanceof Short || value instanceof Byte ) {
         final String type = value instanceof Integer ? "int" : value instanceof Short ? "short" : "byte";
         return new Constant( type, name, value.toString() );
      }
      if ( value instanceof Long ) {
         return new Constant( "long", name, value + "L" );
      }
      return stringConstant( name, value.toString() );
   }

   /**
    * Lengths become an {@code int} when the value fits, so they can be used in {@code @Size}. Larger
    * values become a {@code long}.
    */
   private Constant integerConstant( final String name, final BigInteger value ) {
      if ( value.bitLength() < Integer.SIZE ) {
         return new Constant( "int", name, value.toString() );
      }
      if ( value.bitLength() < Long.SIZE ) {
         return new Constant( "long", name, value + "L" );
      }
      return stringConstant( name, value.toString() );
   }

   private Constant stringConstant( final String name, final String value ) {
      return new Constant( STRING, name, AspectModelJavaUtil.createLiteral( value ) );
   }

   private Constant booleanConstant( final String name, final boolean value ) {
      return new Constant( "boolean", name, String.valueOf( value ) );
   }

   private String uniqueName( final String baseName, final Set<String> usedNames ) {
      String name = baseName;
      int counter = 2;
      while ( usedNames.contains( name ) ) {
         name = baseName + counter++;
      }
      return name;
   }

   private String toTypeName( final String modelElementName ) {
      final String identifier = modelElementName.chars()
            .mapToObj( character -> Character.isJavaIdentifierPart( character ) ? String.valueOf( (char) character ) : "_" )
            .collect( Collectors.joining() );
      final String typeName = StringUtils.capitalize( identifier );
      return SourceVersion.isName( typeName ) && Character.isJavaIdentifierStart( typeName.charAt( 0 ) ) ? typeName : "C" + typeName;
   }

   private String forComment( final String text ) {
      return text.replace( "*/", "*&#47;" ).replace( "}", "&#125;" );
   }
}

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
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import org.eclipse.esmf.metamodel.CollectionValue;
import org.eclipse.esmf.metamodel.ComplexType;
import org.eclipse.esmf.metamodel.Constraint;
import org.eclipse.esmf.metamodel.EntityInstance;
import org.eclipse.esmf.metamodel.Property;
import org.eclipse.esmf.metamodel.ScalarValue;
import org.eclipse.esmf.metamodel.StructureElement;
import org.eclipse.esmf.metamodel.Value;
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

/** Generates compile-time constants for using SAMM constraints in Java annotations. */
public class StaticConstraintConstantsGenerator {
   private static final String HOLDER_SUFFIX = "Constraints";
   private static final String STRING = "String";
   private static final String META = "Meta";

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

   private record ConstraintGroup(
         List<ConstraintClass> constraintClasses, Map<String, ConstraintGroup> children
   ) {}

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
         final Optional<ConstraintGroup> constraintGroup = property.getCharacteristic().flatMap( this::constraintGroup );
         if ( constraintGroup.isEmpty() ) {
            continue;
         }
         final String holderName = uniqueName( toTypeName( property.getName() ) + HOLDER_SUFFIX, reservedHolderNames );
         reservedHolderNames.add( holderName );

         result.append( "/** Values of the Constraints of Property {@code " ).append( forComment( property.getName() ) )
               .append( "}, usable in annotations. */\n" );
         result.append( "public static final class " ).append( holderName ).append( " {\n" );
         result.append( "private " ).append( holderName ).append( "() {}\n\n" );
         appendConstraintGroup( result, constraintGroup.get(), List.of( metaClassName, holderName ) );
         result.append( "}\n\n" );
      }
      return result.toString();
   }

   private void appendConstraintGroup( final StringBuilder result, final ConstraintGroup group,
         final List<String> enclosingClassNames ) {
      final Set<String> usedNames = new HashSet<>( enclosingClassNames );
      usedNames.add( STRING );
      // Reserve the structural names first so adding a named constraint cannot rename a branch.
      group.children().forEach( ( role, child ) -> {
         final String className = uniqueName( role, usedNames );
         usedNames.add( className );
         result.append( "/** Constraint values for " ).append( role ).append( ". */\n" );
         result.append( "public static final class " ).append( className ).append( " {\n" );
         result.append( "private " ).append( className ).append( "() {}\n\n" );
         final List<String> enclosingNames = new ArrayList<>( enclosingClassNames );
         enclosingNames.add( className );
         appendConstraintGroup( result, child, enclosingNames );
         result.append( "}\n\n" );
      } );

      for ( final ConstraintClass constraintClass : group.constraintClasses() ) {
         final String className = uniqueName( constraintClass.baseName(), usedNames );
         usedNames.add( className );
         result.append( "/** " ).append( constraintClass.description() ).append( " */\n" );
         result.append( "public static final class " ).append( className ).append( " {\n" );
         result.append( "private " ).append( className ).append( "() {}\n\n" );
         constraintClass.constants().forEach( constant -> result.append( constant.declaration() ).append( "\n" ) );
         result.append( "}\n\n" );
      }
   }

   // The import tracker spans generated classes. Use the current model to resolve local name
   // collisions.
   private Set<String> namesInScope( final StructureElement element, final List<Property> properties, final String metaClassName,
         final JavaCodeGenerationConfig config ) {
      final Set<String> names = new HashSet<>();
      names.add( metaClassName );
      names.add( AspectModelJavaUtil.generateClassName( element, config ) );
      names.add( META + element.getName() );
      config.importTracker().getUsedImports().stream()
            .filter( usedImport -> !isInGeneratedPackage( usedImport, config ) )
            .map( usedImport -> usedImport.substring( usedImport.lastIndexOf( '.' ) + 1 ) )
            .forEach( names::add );
      if ( element instanceof final ComplexType complexType ) {
         complexType.getExtends().ifPresent( superType -> collectComplexTypeNames( superType, config, names ) );
      }
      final Set<Object> visited = identitySet();
      properties.forEach( property -> property.getCharacteristic()
            .ifPresent( characteristic -> collectTypeNames( characteristic, config, names, visited ) ) );
      return names;
   }

   private static Set<Object> identitySet() {
      return Collections.newSetFromMap( new IdentityHashMap<>() );
   }

   private boolean isInGeneratedPackage( final String usedImport, final JavaCodeGenerationConfig config ) {
      final int lastDot = usedImport.lastIndexOf( '.' );
      return lastDot >= 0 && usedImport.substring( 0, lastDot ).equals( config.packageName() );
   }

   private void collectTypeNames( final Characteristic characteristic, final JavaCodeGenerationConfig config, final Set<String> names,
         final Set<Object> visited ) {
      if ( !visited.add( characteristic ) ) {
         return;
      }
      if ( characteristic instanceof final Trait trait ) {
         collectTypeNames( trait.getBaseCharacteristic(), config, names, visited );
         return;
      }
      if ( characteristic instanceof final Either either ) {
         collectTypeNames( either.getLeft(), config, names, visited );
         collectTypeNames( either.getRight(), config, names, visited );
         return;
      }
      if ( characteristic instanceof final Collection collection ) {
         collection.getElementCharacteristic()
               .ifPresent( elementCharacteristic -> collectTypeNames( elementCharacteristic, config, names, visited ) );
      }
      if ( characteristic instanceof final Enumeration enumeration ) {
         names.add( AspectModelJavaUtil.generateClassName( characteristic, config ) );
         enumeration.getValues().forEach( value -> collectValueTypeNames( value, config, names, visited ) );
      }
      characteristic.getDataType()
            .filter( ComplexType.class::isInstance )
            .map( ComplexType.class::cast )
            .ifPresent( type -> collectComplexTypeNames( type, config, names ) );
   }

   private void collectValueTypeNames( final Value value, final JavaCodeGenerationConfig config, final Set<String> names,
         final Set<Object> visited ) {
      if ( !visited.add( value ) ) {
         return;
      }
      if ( value instanceof final EntityInstance entityInstance ) {
         collectComplexTypeNames( entityInstance.getEntityType(), config, names );
         entityInstance.getAssertions().values().forEach( assertion -> collectValueTypeNames( assertion, config, names, visited ) );
      } else if ( value instanceof final CollectionValue collectionValue ) {
         collectionValue.getValues().forEach( element -> collectValueTypeNames( element, config, names, visited ) );
      }
   }

   // Templates use both the model name and the configured Java name for static meta classes.
   private void collectComplexTypeNames( final ComplexType complexType, final JavaCodeGenerationConfig config, final Set<String> names ) {
      final Set<Object> visited = identitySet();
      Optional<ComplexType> current = Optional.of( complexType );
      while ( current.isPresent() && visited.add( current.get() ) ) {
         final ComplexType type = current.get();
         final String className = AspectModelJavaUtil.generateClassName( type, config );
         names.add( className );
         names.add( META + className );
         names.add( META + type.getName() );
         current = type.getExtends();
      }
   }

   private Optional<ConstraintGroup> constraintGroup( final Characteristic characteristic ) {
      final List<Constraint> constraints = new ArrayList<>();
      Characteristic current = characteristic;
      while ( current instanceof final Trait trait ) {
         constraints.addAll( trait.getConstraints() );
         current = trait.getBaseCharacteristic();
      }
      final Map<String, ConstraintGroup> children = new LinkedHashMap<>();
      if ( current instanceof final Collection collection ) {
         collection.getElementCharacteristic().flatMap( this::constraintGroup ).ifPresent( child -> children.put( "Element", child ) );
      } else if ( current instanceof final Either either ) {
         constraintGroup( either.getLeft() ).ifPresent( child -> children.put( "Left", child ) );
         constraintGroup( either.getRight() ).ifPresent( child -> children.put( "Right", child ) );
      }
      final List<ConstraintClass> constraintClasses = constraintClasses( constraints );
      if ( constraintClasses.isEmpty() && children.isEmpty() ) {
         return Optional.empty();
      }
      return Optional.of( new ConstraintGroup( constraintClasses, children ) );
   }

   private List<ConstraintClass> constraintClasses( final List<Constraint> constraints ) {
      final List<ConstraintClass> result = new ArrayList<>();
      for ( final Constraint constraint : constraints ) {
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
      // Stable ordering keeps numbered names reproducible.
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
         // Decimal bounds in validation annotations must be finite.
         rangeConstraint.getMinValue().filter( this::isFinite ).ifPresent( value -> {
            constants.add( rangeConstant( "MIN_VALUE", value ) );
            constants.add( booleanConstant( "LOWER_BOUND_INCLUSIVE",
                  rangeConstraint.getLowerBoundDefinition() != BoundDefinition.GREATER_THAN ) );
         } );
         rangeConstraint.getMaxValue().filter( this::isFinite ).ifPresent( value -> {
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

   private boolean isFinite( final ScalarValue scalarValue ) {
      final Object value = scalarValue.getValue();
      if ( value instanceof final Double doubleValue ) {
         return Double.isFinite( doubleValue );
      }
      if ( value instanceof final Float floatValue ) {
         return Float.isFinite( floatValue );
      }
      return true;
   }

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

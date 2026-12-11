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

package org.eclipse.esmf.aspectmodel.java;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.esmf.aspectmodel.java.metamodel.StaticMetaModelJavaGenerator;
import org.eclipse.esmf.aspectmodel.java.pojo.AspectModelJavaGenerator;
import org.eclipse.esmf.aspectmodel.loader.AspectModelLoader;
import org.eclipse.esmf.metamodel.Aspect;
import org.eclipse.esmf.test.TestAspect;
import org.eclipse.esmf.test.shared.compiler.JavaCompiler;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;
import org.junit.jupiter.api.Test;

class StaticConstraintConstantsTest extends StaticMetaModelGeneratorTest {
   private static final String PACKAGE = "org.eclipse.esmf.test";

   private static final String MODEL = """
      @prefix : <urn:samm:org.eclipse.esmf.test:1.0.0#> .
      @prefix samm: <urn:samm:org.eclipse.esmf.samm:meta-model:2.2.0#> .
      @prefix samm-c: <urn:samm:org.eclipse.esmf.samm:characteristic:2.2.0#> .
      @prefix xsd: <http://www.w3.org/2001/XMLSchema#> .

      :AspectWithConstraintConstants a samm:Aspect ;
         samm:properties ( :code :count :amount :text :description :entity ) ;
         samm:operations ( ) .

      :code a samm:Property ;
         samm:characteristic :CodeTrait .

      :CodeTrait a samm-c:Trait ;
         samm-c:baseCharacteristic samm-c:Text ;
         samm-c:constraint :MyRegex ;
         samm-c:constraint [
            a samm-c:LengthConstraint ;
            samm-c:minValue "2"^^xsd:nonNegativeInteger ;
            samm-c:maxValue "5"^^xsd:nonNegativeInteger ;
         ] ;
         samm-c:constraint [
            a samm-c:RegularExpressionConstraint ;
            samm:value "[a-z]*" ;
         ] ;
         samm-c:constraint [
            a samm-c:RegularExpressionConstraint ;
            samm:value "[a-c]*" ;
         ] ;
         samm-c:constraint :String .

      :MyRegex a samm-c:RegularExpressionConstraint ;
         samm:value "^[a-z]+$" .

      :String a samm-c:EncodingConstraint ;
         samm:value samm:UTF-8 .

      :count a samm:Property ;
         samm:characteristic [
            a samm-c:Trait ;
            samm-c:baseCharacteristic [
               a samm:Characteristic ;
               samm:dataType xsd:long ;
            ] ;
            samm-c:constraint [
               a samm-c:RangeConstraint ;
               samm-c:minValue "-5"^^xsd:long ;
               samm-c:lowerBoundDefinition samm-c:GREATER_THAN ;
               samm-c:maxValue "1000"^^xsd:long ;
               samm-c:upperBoundDefinition samm-c:LESS_THAN ;
            ] ;
         ] .

      :amount a samm:Property ;
         samm:characteristic [
            a samm-c:Trait ;
            samm-c:baseCharacteristic [
               a samm:Characteristic ;
               samm:dataType xsd:decimal ;
            ] ;
            samm-c:constraint [
               a samm-c:RangeConstraint ;
               samm-c:minValue "0.5"^^xsd:decimal ;
            ] ;
            samm-c:constraint [
               a samm-c:FixedPointConstraint ;
               samm-c:scale "2"^^xsd:positiveInteger ;
               samm-c:integer "4"^^xsd:positiveInteger ;
            ] ;
         ] .

      :text a samm:Property ;
         samm:characteristic [
            a samm-c:Trait ;
            samm-c:baseCharacteristic samm-c:Text ;
            samm-c:constraint [
               a samm-c:LanguageConstraint ;
               samm-c:languageCode "de" ;
            ] ;
         ] .

      :description a samm:Property ;
         samm:characteristic [
            a samm-c:Trait ;
            samm-c:baseCharacteristic samm-c:Text ;
            samm-c:constraint [
               a samm-c:LocaleConstraint ;
               samm-c:localeCode "de-DE" ;
            ] ;
         ] .

      :entity a samm:Property ;
         samm:characteristic [
            a samm-c:SingleEntity ;
            samm:dataType :CodeConstraints ;
         ] .

      :CodeConstraints a samm:Entity ;
         samm:properties ( :name ) .

      :name a samm:Property ;
         samm:characteristic samm-c:Text .
      """;

   /**
    * A class written by a user of the generated code. It uses the constants in Bean Validation
    * annotations, which is only possible
    * with compile-time constants.
    */
   private static final String REQUEST_PARAMETERS = """
      package org.eclipse.esmf.test;

      import java.math.BigDecimal;

      import jakarta.validation.constraints.DecimalMin;
      import jakarta.validation.constraints.Digits;
      import jakarta.validation.constraints.Min;
      import jakarta.validation.constraints.Pattern;
      import jakarta.validation.constraints.Size;

      public class RequestParameters {
         public void find(
               @Pattern( regexp = MetaAspectWithConstraintConstants.CodeConstraints2.MyRegex.VALUE )
               @Size( min = MetaAspectWithConstraintConstants.CodeConstraints2.LengthConstraint.MIN_VALUE,
                     max = MetaAspectWithConstraintConstants.CodeConstraints2.LengthConstraint.MAX_VALUE )
               final String code,
               @Min( MetaAspectWithConstraintConstants.CountConstraints.RangeConstraint.MIN_VALUE )
               final long count,
               @DecimalMin( value = MetaAspectWithConstraintConstants.AmountConstraints.RangeConstraint.MIN_VALUE,
                     inclusive = MetaAspectWithConstraintConstants.AmountConstraints.RangeConstraint.LOWER_BOUND_INCLUSIVE )
               @Digits( integer = MetaAspectWithConstraintConstants.AmountConstraints.FixedPointConstraint.INTEGER,
                     fraction = MetaAspectWithConstraintConstants.AmountConstraints.FixedPointConstraint.SCALE )
               final BigDecimal amount ) {
         }
      }
      """;

   @Test
   void testConstantsForExistingConstraintModel() throws IOException {
      final StaticClassGenerationResult result = TestContext.generateStaticAspectCode().apply( getGenerators(
            TestAspect.ASPECT_WITH_CONSTRAINTS, false, JavaCodeGenerationConfig.SetterStyle.STANDARD ) );
      final Class<?> metaClass = findGeneratedClass( result, "MetaAspectWithConstraints" );

      assertConstants( nested( metaClass, "TestPropertyWithRegularExpressionConstraints", "RegularExpressionConstraint" ),
            Map.of( "VALUE", "^[a-zA-Z]\\.[0-9]" ) );
      assertConstants( nested( metaClass, "TestPropertyWithDecimalMinDecimalMaxRangeConstraintConstraints", "RangeConstraint" ),
            Map.of( "MIN_VALUE", "2.3", "LOWER_BOUND_INCLUSIVE", true, "MAX_VALUE", "10.5", "UPPER_BOUND_INCLUSIVE", true ) );
      assertConstants( nested( metaClass, "TestPropertyWithMinMaxRangeConstraintConstraints", "RangeConstraint" ),
            Map.of( "MIN_VALUE", 1, "LOWER_BOUND_INCLUSIVE", true, "MAX_VALUE", 10, "UPPER_BOUND_INCLUSIVE", true ) );
      assertConstants( nested( metaClass, "TestPropertyRangeConstraintWithFloatTypeConstraints", "RangeConstraint" ),
            Map.of( "MIN_VALUE", "1.0", "LOWER_BOUND_INCLUSIVE", true, "MAX_VALUE", "10.0", "UPPER_BOUND_INCLUSIVE", true ) );
      assertConstants( nested( metaClass, "TestPropertyWithMinMaxLengthConstraintConstraints", "LengthConstraint" ),
            Map.of( "MIN_VALUE", 1, "MAX_VALUE", 10 ) );
      assertConstants( nested( metaClass, "TestPropertyCollectionLengthConstraintConstraints", "LengthConstraint" ),
            Map.of( "MIN_VALUE", 1, "MAX_VALUE", 10 ) );
   }

   @Test
   void testNamesAndValuesOfAllConstraintTypes() throws IOException {
      final GenerationResult result = generate();
      final Class<?> metaClass = findGeneratedClass( result, PACKAGE, "MetaAspectWithConstraintConstants" );

      // "CodeConstraints" is the name of an Entity in the model, so the nested class gets a number to not
      // hide the Entity class
      assertThat( Arrays.stream( metaClass.getDeclaredClasses() ).map( Class::getSimpleName ) )
            .containsExactlyInAnyOrder( "CodeConstraints2", "CountConstraints", "AmountConstraints", "TextConstraints",
                  "DescriptionConstraints" );

      // Named constraints use their name, anonymous constraints the name of their type, and "String" is
      // reserved
      final Class<?> codeConstraints = nested( metaClass, "CodeConstraints2" );
      assertThat( Arrays.stream( codeConstraints.getDeclaredClasses() ).map( Class::getSimpleName ) )
            .containsExactlyInAnyOrder( "MyRegex", "LengthConstraint", "RegularExpressionConstraint", "RegularExpressionConstraint2",
                  "String2" );
      assertConstants( nested( codeConstraints, "MyRegex" ), Map.of( "VALUE", "^[a-z]+$" ) );
      assertConstants( nested( codeConstraints, "LengthConstraint" ), Map.of( "MIN_VALUE", 2, "MAX_VALUE", 5 ) );
      assertConstants( nested( codeConstraints, "RegularExpressionConstraint" ), Map.of( "VALUE", "[a-c]*" ) );
      assertConstants( nested( codeConstraints, "RegularExpressionConstraint2" ), Map.of( "VALUE", "[a-z]*" ) );
      assertConstants( nested( codeConstraints, "String2" ), Map.of( "VALUE", "UTF-8" ) );

      assertConstants( nested( metaClass, "CountConstraints", "RangeConstraint" ),
            Map.of( "MIN_VALUE", -5L, "LOWER_BOUND_INCLUSIVE", false, "MAX_VALUE", 1000L, "UPPER_BOUND_INCLUSIVE", false ) );
      assertConstants( nested( metaClass, "AmountConstraints", "RangeConstraint" ),
            Map.of( "MIN_VALUE", "0.5", "LOWER_BOUND_INCLUSIVE", true ) );
      assertConstants( nested( metaClass, "AmountConstraints", "FixedPointConstraint" ), Map.of( "SCALE", 2, "INTEGER", 4 ) );
      assertConstants( nested( metaClass, "TextConstraints", "LanguageConstraint" ), Map.of( "LANGUAGE_CODE", "de" ) );
      assertConstants( nested( metaClass, "DescriptionConstraints", "LocaleConstraint" ), Map.of( "LOCALE_CODE", "de-DE" ) );
   }

   @Test
   void testConstantsCanBeUsedInValidationAnnotations() throws Exception {
      final GenerationResult result = generate();
      final QualifiedName requestParametersName = new QualifiedName( "RequestParameters", PACKAGE );
      final Map<QualifiedName, String> sources = new LinkedHashMap<>( result.getGeneratedSources() );
      sources.put( requestParametersName, REQUEST_PARAMETERS );
      final List<QualifiedName> loadOrder = new ArrayList<>( sources.keySet() );

      final Class<?> requestParameters = JavaCompiler.compile( loadOrder, sources, List.of() ).compilationUnits()
            .get( requestParametersName );
      final Object instance = requestParameters.getConstructor().newInstance();
      final Method find = requestParameters.getMethod( "find", String.class, long.class, BigDecimal.class );

      // The class is compiled without -parameters, so the parameters are named arg0 (code), arg1 (count)
      // and arg2 (amount)
      // The test only checks which parameters are invalid. This message interpolator needs no Expression
      // Language implementation.
      final Validator validator = Validation.byDefaultProvider().configure()
            .messageInterpolator( new ParameterMessageInterpolator() )
            .buildValidatorFactory()
            .getValidator();
      assertThat( validator.forExecutables().validateParameters( instance, find, new Object[] { "abc", 1L, new BigDecimal( "1.25" ) } ) )
            .isEmpty();
      assertThat( violatedParameters( validator, instance, find, new Object[] { "ABC", 1L, new BigDecimal( "1.25" ) } ) )
            .containsExactly( "find.arg0" );
      assertThat( violatedParameters( validator, instance, find, new Object[] { "abcdef", 1L, new BigDecimal( "1.25" ) } ) )
            .containsExactly( "find.arg0" );
      assertThat( violatedParameters( validator, instance, find, new Object[] { "abc", -10L, new BigDecimal( "0.1" ) } ) )
            .containsExactlyInAnyOrder( "find.arg1", "find.arg2" );
      assertThat( violatedParameters( validator, instance, find, new Object[] { "abc", 1L, new BigDecimal( "1.255" ) } ) )
            .containsExactly( "find.arg2" );
   }

   private List<String> violatedParameters( final Validator validator, final Object instance, final Method method,
         final Object[] arguments ) {
      final Set<ConstraintViolation<Object>> violations = validator.forExecutables().validateParameters( instance, method, arguments );
      return violations.stream().map( violation -> violation.getPropertyPath().toString() ).toList();
   }

   private GenerationResult generate() throws IOException {
      final Aspect aspect = new AspectModelLoader().load( MODEL, URI.create( "inmemory" ) ).aspect();
      final JavaCodeGenerationConfig config = JavaCodeGenerationConfigBuilder.builder()
            .enableJacksonAnnotations( false )
            .executeLibraryMacros( false )
            .packageName( PACKAGE )
            .build();
      return TestContext.generateStaticAspectCode().apply( List.of( new AspectModelJavaGenerator( aspect, config ),
            new StaticMetaModelJavaGenerator( aspect, config ) ) );
   }

   private static Class<?> nested( final Class<?> outerClass, final String... simpleNames ) {
      Class<?> current = outerClass;
      for ( final String simpleName : simpleNames ) {
         final Class<?> parent = current;
         current = Arrays.stream( parent.getDeclaredClasses() )
               .filter( nestedClass -> nestedClass.getSimpleName().equals( simpleName ) )
               .findFirst()
               .orElseThrow( () -> new AssertionError( "No nested class " + simpleName + " in " + parent.getName() ) );
      }
      return current;
   }

   private static void assertConstants( final Class<?> constantsClass, final Map<String, Object> expectedConstants ) {
      final Field[] fields = constantsClass.getDeclaredFields();
      assertThat( fields ).extracting( Field::getName ).containsExactlyInAnyOrderElementsOf( expectedConstants.keySet() );
      for ( final Field field : fields ) {
         assertThat( Modifier.isPublic( field.getModifiers() ) && Modifier.isStatic( field.getModifiers() )
               && Modifier.isFinal( field.getModifiers() ) ).as( field.getName() + " is public static final" ).isTrue();
         try {
            assertThat( field.get( null ) ).as( field.getName() ).isEqualTo( expectedConstants.get( field.getName() ) );
         } catch ( final IllegalAccessException exception ) {
            throw new AssertionError( exception );
         }
      }
   }
}

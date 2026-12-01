/*
 * Copyright (c) 2023 Robert Bosch Manufacturing Solutions GmbH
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
package org.eclipse.esmf.aspectmodel.aas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import javax.xml.XMLConstants;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import javax.xml.validation.Validator;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.eclipse.digitaltwin.aas4j.v3.dataformat.core.DeserializationException;
import org.eclipse.digitaltwin.aas4j.v3.dataformat.xml.XmlDeserializer;
import org.eclipse.digitaltwin.aas4j.v3.model.AasSubmodelElements;
import org.eclipse.digitaltwin.aas4j.v3.model.AbstractLangString;
import org.eclipse.digitaltwin.aas4j.v3.model.ConceptDescription;
import org.eclipse.digitaltwin.aas4j.v3.model.DataSpecificationContent;
import org.eclipse.digitaltwin.aas4j.v3.model.DataSpecificationIec61360;
import org.eclipse.digitaltwin.aas4j.v3.model.DataTypeDefXsd;
import org.eclipse.digitaltwin.aas4j.v3.model.DataTypeIec61360;
import org.eclipse.digitaltwin.aas4j.v3.model.EmbeddedDataSpecification;
import org.eclipse.digitaltwin.aas4j.v3.model.Environment;
import org.eclipse.digitaltwin.aas4j.v3.model.Key;
import org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.MultiLanguageProperty;
import org.eclipse.digitaltwin.aas4j.v3.model.Property;
import org.eclipse.digitaltwin.aas4j.v3.model.Qualifier;
import org.eclipse.digitaltwin.aas4j.v3.model.Reference;
import org.eclipse.digitaltwin.aas4j.v3.model.ReferenceElement;
import org.eclipse.digitaltwin.aas4j.v3.model.ReferenceTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElement;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElementCollection;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElementList;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultOperation;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProperty;

import org.eclipse.esmf.aspectmodel.generator.AspectArtifact;
import org.eclipse.esmf.aspectmodel.loader.AspectModelLoader;
import org.eclipse.esmf.metamodel.Aspect;
import org.eclipse.esmf.metamodel.Characteristic;
import org.eclipse.esmf.metamodel.datatype.SammType;
import org.eclipse.esmf.test.TestAspect;
import org.eclipse.esmf.test.TestResources;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.xml.sax.SAXException;

import io.vavr.control.Try;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AspectModelAasGeneratorTest {

   // The AAS XML Schema is also present in the AAS4j library for testing purposes. So we can read
   // the file from the classpath
   public static final String XML_XSD_AAS_SCHEMA_LOCATION = "/AAS.xsd";

   @Test
   void generateAasxWithAspectDataForMultilanguageText() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspectWithData( TestAspect.ASPECT_WITH_MULTI_LANGUAGE_TEXT );
      assertThat( env.getSubmodels() )
            .singleElement()
            .satisfies( subModel -> assertThat( subModel.getSubmodelElements() )
                  .singleElement()
                  .satisfies( property -> assertThat( property ).asInstanceOf( type( MultiLanguageProperty.class ) )
                        .extracting( MultiLanguageProperty::getValue )
                        .asInstanceOf( InstanceOfAssertFactories.LIST )
                        .hasSize( 2 )
                        .allSatisfy( langString -> assertThat( List.of( "en", "de" ) )
                              .contains( ( (AbstractLangString) langString ).getLanguage() ) ) ) );
   }

   @Test
   void generateAasxWithAspectDataForEitherWithEntity() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspectWithData( TestAspect.ASPECT_WITH_EITHER_WITH_COMPLEX_TYPES );
      assertThat( env.getSubmodels() )
            .singleElement()
            .satisfies( subModel -> assertThat( subModel.getSubmodelElements() )
                  .anySatisfy( sme -> assertThat( sme ).asInstanceOf( type( SubmodelElementList.class ) )
                        .extracting( SubmodelElementList::getValue )
                        .asInstanceOf( InstanceOfAssertFactories.LIST )
                        .anySatisfy( entity -> assertThat( entity ).asInstanceOf( type( SubmodelElementCollection.class ) )
                              .extracting( SubmodelElementCollection::getValue )
                              .asInstanceOf( InstanceOfAssertFactories.LIST )
                              .singleElement( type( Property.class ) )
                              .extracting( Property::getValue )
                              .isEqualTo( "The result" ) ) ) );
   }

   @Test
   void generateAasxWithAspectDataForNestedEntityLists() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspectWithData( TestAspect.ASPECT_WITH_NESTED_ENTITY_LIST );
      assertThat( env.getSubmodels() )
            .singleElement()
            .satisfies( subModel -> assertThat( subModel.getSubmodelElements() )
                  .anySatisfy( sme -> {
                     assertThat( sme ).asInstanceOf( type( SubmodelElementList.class ) )
                           .extracting( SubmodelElementList::getValue )
                           .asInstanceOf( InstanceOfAssertFactories.LIST )
                           .anySatisfy( entity -> assertThat( entity ).asInstanceOf( type( SubmodelElementCollection.class ) )
                                 .extracting( SubmodelElementCollection::getValue )
                                 .asInstanceOf( InstanceOfAssertFactories.LIST )
                                 .anySatisfy( property -> assertThat( property ).asInstanceOf( type( Property.class ) )
                                       .extracting( Property::getValue )
                                       .isEqualTo( "2.25" ) ) );
                     assertThat( ( (SubmodelElementList) sme ).getOrderRelevant() ).isTrue();
                     assertThat( ( (SubmodelElementList) sme ).getTypeValueListElement() )
                           .isEqualTo( AasSubmodelElements.SUBMODEL_ELEMENT_COLLECTION );
                  }
                  ) );
   }

   @Test
   void generateAasxWithAspectDataForCollectionProperty() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspectWithData( TestAspect.ASPECT_WITH_COLLECTION_OF_SIMPLE_TYPE );
      assertThat( env.getSubmodels() )
            .singleElement()
            .satisfies( subModel -> assertThat( subModel.getSubmodelElements() )
                  .anySatisfy( sme -> assertThat( sme ).asInstanceOf( type( SubmodelElementList.class ) )
                        .satisfies( list -> {
                           assertThat( list.getTypeValueListElement() ).isEqualTo( AasSubmodelElements.PROPERTY );
                           assertThat( list.getValueTypeListElement() ).isEqualTo( DataTypeDefXsd.INT );
                           assertThat( list.getValue() ).allSatisfy( element -> assertThat( element ).isInstanceOf( Property.class ) );
                           assertThat( list.getValue() )
                                 .extracting( element -> ( (Property) element ).getValue() )
                                 .containsExactly( "1", "2", "3", "4", "5", "6" );
                        } ) ) );
   }

   @Test
   void generateAasxWithAspectDataForStringCollectionPreservesItemBoundaries() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspectWithData( TestAspect.ASPECT_WITH_MULTIPLE_COLLECTIONS_OF_SIMPLE_TYPE );
      assertThat( env.getSubmodels() )
            .singleElement()
            .satisfies( subModel -> {
               assertThat( subModel.getSubmodelElements() )
                     .anySatisfy( sme -> assertThat( sme ).asInstanceOf( type( SubmodelElementList.class ) )
                           .satisfies( list -> {
                              assertThat( list.getIdShort() ).isEqualTo( "testListInt" );
                              assertThat( list.getTypeValueListElement() ).isEqualTo( AasSubmodelElements.PROPERTY );
                              assertThat( list.getValueTypeListElement() ).isEqualTo( DataTypeDefXsd.INT );
                              assertThat( list.getValue() )
                                    .allSatisfy( element -> assertThat( element ).isInstanceOf( Property.class ) );
                              assertThat( list.getValue() )
                                    .extracting( element -> ( (Property) element ).getValue() )
                                    .containsExactly( "1", "2", "3", "4", "5", "6" );
                              assertThat( list.getValue() ).allSatisfy( element -> {
                                 assertThat( element.getIdShort() ).isNull();
                                 assertThat( element.getSemanticId() ).isNull();
                              } );
                           } ) )
                     .anySatisfy( sme -> assertThat( sme ).asInstanceOf( type( SubmodelElementList.class ) )
                           .satisfies( list -> {
                              assertThat( list.getIdShort() ).isEqualTo( "testListString" );
                              assertThat( list.getTypeValueListElement() ).isEqualTo( AasSubmodelElements.PROPERTY );
                              assertThat( list.getValueTypeListElement() ).isEqualTo( DataTypeDefXsd.STRING );
                              assertThat( list.getValue() )
                                    .allSatisfy( element -> assertThat( element ).isInstanceOf( Property.class ) );
                              assertThat( list.getValue() )
                                    .extracting( element -> ( (Property) element ).getValue() )
                                    .containsExactly( "a,b", "c" );
                              assertThat( list.getValue() ).allSatisfy( element -> {
                                 assertThat( element.getIdShort() ).isNull();
                                 assertThat( element.getSemanticId() ).isNull();
                              } );
                           } ) );
            } );
   }

   @Test
   void generateAasxWithAspectDataForEmptyCollectionKeepsListType() throws DeserializationException {
      final byte[] contentFromAspectWithData = getContentFromAspectWithData( TestAspect.ASPECT_WITH_COLLECTION_OF_SIMPLE_TYPE,
            "{\"testList\": []}" );
      final Environment env = loadAasx( contentFromAspectWithData );
      assertThat( env.getSubmodels() )
            .singleElement()
            .satisfies( subModel -> assertThat( subModel.getSubmodelElements() )
                  .anySatisfy( sme -> assertThat( sme ).asInstanceOf( type( SubmodelElementList.class ) )
                        .satisfies( list -> {
                           assertThat( list.getValue() ).isEmpty();
                           assertThat( list.getTypeValueListElement() ).isEqualTo( AasSubmodelElements.PROPERTY );
                        } ) ) );
   }

   @Test
   void generateAasxWithAspectDataForEmptyCollectionIsSchemaValid() {
      final byte[] contentFromAspectWithData = getContentFromAspectWithData( TestAspect.ASPECT_WITH_COLLECTION_OF_SIMPLE_TYPE,
            "{\"testList\": []}" );
      validate( new ByteArrayInputStream( contentFromAspectWithData ) );
   }

   @Test
   void generateAasxWithAspectDataForEmptyCollectionOfEntityKeepsListType() throws DeserializationException {
      final byte[] contentFromAspectWithData = getContentFromAspectWithData( TestAspect.ASPECT_WITH_ENTITY_LIST,
            "{\"testList\": []}" );
      final Environment env = loadAasx( contentFromAspectWithData );
      assertThat( env.getSubmodels() )
            .singleElement()
            .satisfies( subModel -> assertThat( subModel.getSubmodelElements() )
                  .anySatisfy( sme -> assertThat( sme ).asInstanceOf( type( SubmodelElementList.class ) )
                        .satisfies( list -> {
                           assertThat( list.getValue() ).isEmpty();
                           assertThat( list.getTypeValueListElement() ).isEqualTo( AasSubmodelElements.SUBMODEL_ELEMENT_COLLECTION );
                        } ) ) );
   }

   @Test
   void generateAasxWithAspectDataForEmptyCollectionOfEntityIsSchemaValid() {
      final byte[] contentFromAspectWithData = getContentFromAspectWithData( TestAspect.ASPECT_WITH_ENTITY_LIST,
            "{\"testList\": []}" );
      validate( new ByteArrayInputStream( contentFromAspectWithData ) );
   }

   @Test
   void generateAasxWithAspectDataForCollectionPropertyWithCustomMapper() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspectWithData( TestAspect.ASPECT_WITH_COLLECTION_OF_SIMPLE_TYPE,
            List.of( new IntegerCollectionMapper() ) );
      assertThat( env.getSubmodels() )
            .singleElement()
            .satisfies( subModel -> assertThat( subModel.getSubmodelElements() )
                  .anySatisfy( sme -> assertThat( sme ).asInstanceOf( type( SubmodelElementList.class ) )
                        .extracting( SubmodelElementList::getValue )
                        .asInstanceOf( InstanceOfAssertFactories.LIST )
                        .allSatisfy( element -> assertThat( element ).asInstanceOf( type( DefaultProperty.class ) )
                              .extracting( DefaultProperty::getValue )
                              .satisfies(
                                    intString -> assertThat( Integer.parseInt( intString ) ).isBetween( 1, 6 ) ) ) ) );
   }

   @Test
   void testGenerateAasxFromAspectModelWithListAndAdditionalProperty() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_LIST_AND_ADDITIONAL_PROPERTY );
      assertThat( env.getConceptDescriptions() ).hasSize( 3 );
      assertThat( env.getSubmodels() ).hasSize( 1 );
      assertThat( env.getSubmodels().getFirst().getSubmodelElements() ).hasSize( 2 );

      final Set<String> semanticIds =
            Set.of( "urn:samm:org.eclipse.esmf.test:1.0.0#testProperty",
                  "urn:samm:org.eclipse.esmf.test:1.0.0#testPropertyTwo" );

      checkDataSpecificationIec61360( semanticIds, env );
   }

   @Test
   void testGenerateAasxFromAspectModelWithEntity() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_ENTITY );
      assertThat( env.getSubmodels() ).hasSize( 1 );
      assertThat( env.getSubmodels().getFirst().getSubmodelElements() ).hasSize( 1 );
      final Submodel submodel = env.getSubmodels().getFirst();
      assertThat( submodel.getSubmodelElements().getFirst() ).isInstanceOfSatisfying( SubmodelElementCollection.class, collection -> {
         assertThat( collection.getIdShort() ).isEqualTo( "testProperty" );

         final SubmodelElement property = collection.getValue().stream().findFirst().get();
         assertThat( property.getIdShort() ).isEqualTo( "entityProperty" );
         assertThat( submodel.getSupplementalSemanticIds() ).anySatisfy( ref -> {
            assertThat( ref.getType() ).isEqualTo( ReferenceTypes.EXTERNAL_REFERENCE );
            assertThat( ref.getKeys().getFirst().getType() ).isEqualTo( KeyTypes.GLOBAL_REFERENCE );
            assertThat( ref.getKeys().getFirst().getValue() ).isEqualTo( "http://example.com/" );
         } );
      } );

      getDataSpecificationIec61360( "urn:samm:org.eclipse.esmf.test:1.0.0#testProperty", env );
   }

   @Test
   void testGenerateAasxFromAspectModelWithCollection() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_COLLECTION );
      assertThat( env.getSubmodels() ).hasSize( 1 );
      assertThat( env.getSubmodels().getFirst().getSubmodelElements() ).hasSize( 1 );
      final SubmodelElement submodelElement = env.getSubmodels().getFirst().getSubmodelElements().getFirst();
      assertThat( submodelElement ).asInstanceOf( type( SubmodelElementList.class ) )
            .satisfies( submodelElementList -> {
               assertThat( submodelElementList.getIdShort() ).isEqualTo( "testProperty" );
               assertThat( submodelElementList.getTypeValueListElement() ).isEqualTo( AasSubmodelElements.PROPERTY );
               assertThat( submodelElementList.getValueTypeListElement() ).isEqualTo( DataTypeDefXsd.STRING );
               assertThat( submodelElementList.getOrderRelevant() ).isFalse();
            } );

      assertThat( submodelElement.getSemanticId().getKeys().getFirst().getType() ).isEqualTo( KeyTypes.GLOBAL_REFERENCE );

      getDataSpecificationIec61360( "urn:samm:org.eclipse.esmf.test:1.0.0#testProperty", env );
   }

   @Test
   void testGenerateAasxFromAspectModelWithList() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_LIST );
      assertThat( env.getSubmodels() ).hasSize( 1 );
      assertThat( env.getSubmodels().getFirst().getSubmodelElements() ).hasSize( 1 );
      final SubmodelElement submodelElement = env.getSubmodels().getFirst().getSubmodelElements().getFirst();
      assertThat( submodelElement ).asInstanceOf( type( SubmodelElementList.class ) )
            .satisfies( submodelElementList -> {
               assertThat( submodelElementList.getIdShort() ).isEqualTo( "testProperty" );
               assertThat( submodelElementList.getTypeValueListElement() ).isEqualTo( AasSubmodelElements.PROPERTY );
               assertThat( submodelElementList.getValueTypeListElement() ).isEqualTo( DataTypeDefXsd.STRING );
               assertThat( submodelElementList.getOrderRelevant() ).isTrue();
            } );

      assertThat( submodelElement.getSemanticId().getKeys().getFirst().getType() ).isEqualTo( KeyTypes.GLOBAL_REFERENCE );

      getDataSpecificationIec61360( "urn:samm:org.eclipse.esmf.test:1.0.0#testProperty", env );
   }

   @Test
   void testGenerateAasxFromAspectModelWithSet() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_SET );
      assertThat( env.getSubmodels() ).hasSize( 1 );
      assertThat( env.getSubmodels().getFirst().getSubmodelElements() ).hasSize( 1 );
      final SubmodelElement submodelElement = env.getSubmodels().getFirst().getSubmodelElements().getFirst();
      assertThat( submodelElement ).asInstanceOf( type( SubmodelElementList.class ) )
            .satisfies( submodelElementList -> {
               assertThat( submodelElementList.getIdShort() ).isEqualTo( "testProperty" );
               assertThat( submodelElementList.getTypeValueListElement() ).isEqualTo( AasSubmodelElements.PROPERTY );
               assertThat( submodelElementList.getValueTypeListElement() ).isEqualTo( DataTypeDefXsd.STRING );
               assertThat( submodelElementList.getOrderRelevant() ).isFalse();
            } );
      assertThat( submodelElement.getSemanticId().getKeys().getFirst().getType() ).isEqualTo( KeyTypes.GLOBAL_REFERENCE );

      getDataSpecificationIec61360( "urn:samm:org.eclipse.esmf.test:1.0.0#testProperty", env );
   }

   @Test
   void testGenerateAasxFromAspectModelWithSortedSet() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_SORTED_SET );
      assertThat( env.getSubmodels() ).hasSize( 1 );
      assertThat( env.getSubmodels().getFirst().getSubmodelElements() ).hasSize( 1 );
      final SubmodelElement submodelElement = env.getSubmodels().getFirst().getSubmodelElements().getFirst();
      assertThat( submodelElement ).as( "SubmodelElement is not a SubmodelElementList" ).isInstanceOf( SubmodelElementList.class );
      assertThat( ( ( (SubmodelElementList) submodelElement ) ).getOrderRelevant() ).isTrue();
      assertThat( submodelElement.getIdShort() ).isEqualTo( "testProperty" );
      assertThat( submodelElement.getSemanticId().getKeys().getFirst().getType() ).isEqualTo( KeyTypes.GLOBAL_REFERENCE );

      getDataSpecificationIec61360( "urn:samm:org.eclipse.esmf.test:1.0.0#testProperty", env );
   }

   @Test
   void testGenerateAasxFromAspectModelWithEitherWithComplexTypes() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_EITHER_WITH_COMPLEX_TYPES );
      assertThat( env.getSubmodels() ).hasSize( 1 );
      assertThat( env.getSubmodels().getFirst().getSubmodelElements() ).hasSize( 1 );
      final SubmodelElementList elementCollection =
            ( (SubmodelElementList) env.getSubmodels().getFirst().getSubmodelElements().getFirst() );
      final Set<String> entityNames = Set.of( "LeftEntity", "RightEntity" );
      assertThat( elementCollection.getValue() ).as( "Neither left nor right entity contained." )
            .anyMatch( x -> entityNames.contains( x.getIdShort() ) );

      final Set<String> semanticIds =
            Set.of( "urn:samm:org.eclipse.esmf.test:1.0.0#result",
                  "urn:samm:org.eclipse.esmf.test:1.0.0#error" );

      checkDataSpecificationIec61360( semanticIds, env );
   }

   @Test
   void testGenerateAasxFromAspectModelWithQuantifiable() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_QUANTIFIABLE_WITH_UNIT );
      assertThat( env.getSubmodels() ).hasSize( 1 );
      assertThat( env.getSubmodels().getFirst().getSubmodelElements() ).hasSize( 1 );
      final SubmodelElement submodelElement = env.getSubmodels().getFirst().getSubmodelElements().getFirst();
      assertThat( submodelElement.getIdShort() ).isEqualTo( "testProperty" );

      final DataSpecificationContent dataSpecificationContent = getDataSpecificationIec61360(
            "urn:samm:org.eclipse.esmf.test:1.0.0#testProperty", env );

      assertThat( ( (DataSpecificationIec61360) dataSpecificationContent ).getUnit() ).isEqualTo( "percent" );
   }

   @Test
   void testDataTypesWithAndWithoutUnit() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_DATA_TYPES );

      final Map<String, DataTypeIec61360> expectedDataTypes = Map.of(
            "decimalWithoutUnitProperty", DataTypeIec61360.REAL_COUNT,
            "decimalDurationWithUnitProperty", DataTypeIec61360.REAL_MEASURE,
            "floatEnumerationProperty", DataTypeIec61360.REAL_COUNT,
            "floatQuantifiableWithUnitProperty", DataTypeIec61360.REAL_MEASURE,
            "floatWithoutUnitProperty", DataTypeIec61360.REAL_COUNT,
            "decimalMeasureWithUnitProperty", DataTypeIec61360.REAL_MEASURE,
            "integerWithoutUnitProperty", DataTypeIec61360.INTEGER_COUNT,
            "integerMeasureWithUnitProperty", DataTypeIec61360.INTEGER_MEASURE );

      expectedDataTypes.forEach( ( property, dataType ) -> {
         final DataSpecificationIec61360 dataSpecification = (DataSpecificationIec61360) env.getConceptDescriptions().stream()
               .filter( conceptDescription -> conceptDescription.getIdShort().equals( property ) )
               .findFirst()
               .get()
               .getEmbeddedDataSpecifications()
               .stream()
               .findFirst()
               .get()
               .getDataSpecificationContent();
         assertThat( dataSpecification.getDataType() ).as( property ).isEqualTo( dataType );
      } );
   }

   @Test
   void testGenerateAasxFromBammWithConstraint() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_CONSTRAINT );
      assertThat( env.getSubmodels() ).hasSize( 1 );
      assertThat( env.getSubmodels().getFirst().getSubmodelElements() ).hasSize( 6 );
      final SubmodelElement submodelElement =
            env.getSubmodels().getFirst().getSubmodelElements().stream()
                  .filter( x -> x.getIdShort().equals( "stringLcProperty" ) )
                  .findFirst()
                  .orElseThrow();
      assertThat( submodelElement.getIdShort() ).isEqualTo( "stringLcProperty" );

      final Set<String> semanticIds =
            Set.of( "urn:samm:org.eclipse.esmf.test:1.0.0#stringLcProperty",
                  "urn:samm:org.eclipse.esmf.test:1.0.0#doubleRcProperty",
                  "urn:samm:org.eclipse.esmf.test:1.0.0#intRcProperty",
                  "urn:samm:org.eclipse.esmf.test:1.0.0#bigIntRcProperty",
                  "urn:samm:org.eclipse.esmf.test:1.0.0#floatRcProperty",
                  "urn:samm:org.eclipse.esmf.test:1.0.0#stringRegexcProperty" );

      checkDataSpecificationIec61360( semanticIds, env );
   }

   @Test
   void testOptionalPropertyHasZeroToOneCardinalityQualifier() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_OPTIONAL_PROPERTY );
      final SubmodelElement element = env.getSubmodels().getFirst().getSubmodelElements().getFirst();
      assertThat( element.getQualifiers() )
            .hasSize( 1 )
            .first()
            .satisfies( qualifier -> {
               assertThat( qualifier.getType() ).isEqualTo( AspectModelAasVisitor.CARDINALITY_QUALIFIER_TYPE );
               assertThat( qualifier.getValue() ).isEqualTo( "ZeroToOne" );
               assertThat( qualifier.getValueType() ).isEqualTo( DataTypeDefXsd.STRING );
               assertThat( qualifier.getSemanticId().getKeys() )
                     .singleElement()
                     .satisfies( key -> assertThat( key.getValue() )
                           .isEqualTo( AspectModelAasVisitor.CARDINALITY_QUALIFIER_SEMANTIC_ID ) );
            } );
   }

   @Test
   void testGenerateAasxFromAspectModelWithRecursivePropertyWithOptional() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_RECURSIVE_PROPERTY_WITH_OPTIONAL );
      assertThat( env.getSubmodels() ).hasSize( 1 );
   }

   @Test
   void testGenerateAasxFromAspectModelWithCode() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_CODE );
      assertThat( env.getConceptDescriptions() ).hasSize( 2 );
      assertThat( env.getSubmodels() ).hasSize( 1 );
      assertThat( env.getSubmodels().getFirst().getSubmodelElements() ).hasSize( 1 );
      final Property submodelElement = (Property) env.getSubmodels().getFirst().getSubmodelElements().getFirst();
      assertThat( submodelElement.getValueType() ).isEqualTo( DataTypeDefXsd.INT );

      getDataSpecificationIec61360( "urn:samm:org.eclipse.esmf.test:1.0.0#testProperty", env );
   }

   @Test
   void testGenerateAasxFromAspectModelWithEnumeration() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_ENUMERATION );

      assertThat( env.getConceptDescriptions() ).hasSize( 2 );

      final DataSpecificationIec61360 dataSpecificationContent = (DataSpecificationIec61360) env.getConceptDescriptions().stream()
            .filter( conceptDescription -> conceptDescription.getIdShort().equals( "testProperty" ) )
            .findFirst()
            .get()
            .getEmbeddedDataSpecifications()
            .stream()
            .findFirst()
            .get()
            .getDataSpecificationContent();
      assertThat( dataSpecificationContent.getValueList().getValueReferencePairs() ).hasSize( 3 );

      assertThat( env.getSubmodels() ).hasSize( 1 );
      assertThat( env.getSubmodels().getFirst().getSubmodelElements() ).hasSize( 1 );
      final Property submodelElement = (Property) env.getSubmodels().getFirst().getSubmodelElements().getFirst();
      assertThat( submodelElement.getValueType() ).isEqualTo( DataTypeDefXsd.INTEGER );
   }

   /*
    * Anonymous enumeration in test has no URN for enum values but is required for Concept Description
    * referencing
    */
   @ParameterizedTest
   @Execution( ExecutionMode.CONCURRENT )
   // Disable ASPECT_WITH_OPERATION test until aas4j is upgraded to v1.0.5 or higher.
   // Current version fails to properly serialize operations with multiple inputs
   @EnumSource( value = TestAspect.class,
      names = { "ASPECT_WITH_OPERATION" },
      mode = EnumSource.Mode.EXCLUDE )
   void testGeneration( final TestAspect testAspect ) throws DeserializationException {
      final String aasXmlString = aspectToAasXml( testAspect );
      final byte[] aasXmlInput = aasXmlString.getBytes();

      final String aasXml = new String( aasXmlInput );
      assertThat( aasXml ).doesNotContain( "DefaultScalarValue[" );
      assertThat( aasXml ).doesNotContain( "DefaultEntity[" );
      assertThat( aasXml ).doesNotContain( "Optional[" );

      final Environment env = loadAasx( new ByteArrayInputStream( aasXmlInput ) );
      assertThat( env.getSubmodels() ).isNotEmpty();
      validate( new ByteArrayInputStream( aasXmlInput ) );
   }

   @Test
   void testGenerateAasxFromAspectModelWithOperations() throws DeserializationException {
      final Environment environment = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_OPERATION );

      final List<SubmodelElement> operations = environment.getSubmodels().getFirst().getSubmodelElements();
      final DefaultOperation operation1 = (DefaultOperation) operations.getFirst();
      assertThat( operation1.getSemanticId() ).isNotNull();
      assertThat( operation1.getSemanticId().getType() ).isEqualTo( ReferenceTypes.EXTERNAL_REFERENCE );
      assertThat( operation1.getSemanticId().getKeys() ).singleElement().satisfies( key -> {
         assertThat( key.getType() ).isEqualTo( KeyTypes.GLOBAL_REFERENCE );
         assertThat( key.getValue() ).isEqualTo( "urn:samm:org.eclipse.esmf.test:1.0.0#" + operation1.getIdShort() );
      } );
      assertThat(
            environment.getConceptDescriptions().stream().filter( cd -> cd.getIdShort().equals( operation1.getIdShort() ) ) ).isNotNull();

      final DefaultOperation operation2 = (DefaultOperation) operations.getFirst();
      assertThat( operation2.getSemanticId() ).isNotNull();
      assertThat(
            environment.getConceptDescriptions().stream().filter( cd -> cd.getIdShort().equals( operation2.getIdShort() ) ) ).isNotNull();

      assertThat( environment.getConceptDescriptions() ).hasSizeGreaterThanOrEqualTo( 5 );
   }

   @Test
   void testGeneratedAasxFromAspectModelWithPropertiesWithDescriptions() throws DeserializationException {
      final Environment environment = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_PROPERTY_WITH_DESCRIPTIONS );

      final Property property = (Property) environment.getSubmodels().getFirst().getSubmodelElements().getFirst();

      assertThat( environment.getSubmodels().getFirst().getSubmodelElements() ).hasSize( 1 );
      assertThat( environment.getConceptDescriptions() ).hasSize( 2 );
      assertThat( environment.getConceptDescriptions().get( 1 ).getEmbeddedDataSpecifications() ).hasSize( 1 );

      final DataSpecificationIec61360 dataSpecificationIec61360 =
            (DataSpecificationIec61360) environment.getConceptDescriptions().get( 1 ).getEmbeddedDataSpecifications().getFirst()
                  .getDataSpecificationContent();

      assertThat( dataSpecificationIec61360.getDefinition().getFirst().getText() ).isEqualTo( "Test Description" );
      assertThat( property.getDescription() ).isEmpty();
   }

   @Test
   void testGeneratedAasxFromAspectModelSemanticIdsAreGlobalReferences() throws DeserializationException {
      final Environment environment = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_PROPERTY_WITH_DESCRIPTIONS );

      final Property property = (Property) environment.getSubmodels().getFirst().getSubmodelElements().getFirst();

      assertThat( environment.getSubmodels().getFirst().getSubmodelElements() ).hasSize( 1 );
      assertThat( environment.getSubmodels().getFirst().getSemanticId().getKeys().getFirst().getType() )
            .isEqualTo( KeyTypes.GLOBAL_REFERENCE );
      assertThat( environment.getConceptDescriptions() ).hasSize( 2 );
      assertThat( environment.getConceptDescriptions().get( 1 ).getEmbeddedDataSpecifications() ).hasSize( 1 );
      assertThat( property.getDescription() ).isEmpty();
      assertThat( property.getSemanticId().getKeys().getFirst().getType() ).isEqualTo( KeyTypes.GLOBAL_REFERENCE );
   }

   @Test
   void testReferenceCharacteristicGeneratesReferenceElement() throws DeserializationException {
      final Environment environment = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_REFERENCE );

      assertThat( environment.getSubmodels().getFirst().getSubmodelElements() )
            .singleElement( type( ReferenceElement.class ) )
            .satisfies( referenceElement -> {
               assertThat( referenceElement.getIdShort() ).isEqualTo( "myRef" );
               assertThat( referenceElement.getSemanticId().getKeys().getFirst().getValue() )
                     .isEqualTo( "urn:samm:org.eclipse.esmf.test:1.0.0#myRef" );
               assertThat( referenceElement.getValue().getType() ).isEqualTo( ReferenceTypes.EXTERNAL_REFERENCE );
               assertThat( referenceElement.getValue().getKeys() )
                     .singleElement()
                     .satisfies( key -> {
                        assertThat( key.getType() ).isEqualTo( KeyTypes.GLOBAL_REFERENCE );
                        assertThat( key.getValue() ).isEqualTo( "urn:example:target-element" );
                     } );
            } );
   }

   @Test
   void testAspectWithPayloadName() throws DeserializationException {
      final Environment environment = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_PROPERTY_WITH_PAYLOAD_NAME );

      final Property property = (Property) environment.getSubmodels().getFirst().getSubmodelElements().getFirst();
      assertThat( environment.getSubmodels().getFirst().getSubmodelElements() ).hasSize( 1 );
      assertThat( environment.getSubmodels().getFirst().getSubmodelElements().getFirst().getIdShort() ).isEqualTo( property.getIdShort() );
   }

   @Test
   void testEntityCollectionUsesPayloadNamesForSubmodelElementListAndNestedProperties() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_ENTITY_COLLECTION_WITH_PAYLOAD_NAMES );
      final Submodel sm = env.getSubmodels().getFirst();
      final SubmodelElementList sml = (SubmodelElementList) sm.getSubmodelElements().getFirst();

      assertThat( sml.getIdShort() ).isEqualTo( "PartSources" );

      final SubmodelElementCollection smc = (SubmodelElementCollection) sml.getValue().getFirst();
      assertThat( smc.getIdShort() ).isNull();
      assertThat( smc.getValue() )
            .extracting( SubmodelElement::getIdShort )
            .containsExactly( "NameOfSupplier", "EmailAddressOfSupplier" );
   }

   @Test
   void testSubmodelListSemanticIdIsPropertyUrnEntityCollection() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_ENTITY_COLLECTION );

      assertThat( env.getSubmodels() ).hasSize( 1 );
      final Submodel sm = env.getSubmodels().getFirst();
      assertThat( sm.getSubmodelElements() ).hasSize( 1 );
      assertThat( sm.getSubmodelElements().getFirst() ).isInstanceOf( SubmodelElementList.class );

      final SubmodelElementList sml = (SubmodelElementList) sm.getSubmodelElements().getFirst();

      assertThat( sml.getSemanticId() ).isNotNull();
      assertThat( sml.getSemanticId().getKeys() ).isNotEmpty();
      assertThat( sml.getSemanticId().getKeys().getFirst().getValue() )
            .isEqualTo( "urn:samm:org.eclipse.esmf.test:1.0.0#testProperty" );
      assertThat( sml.getSemanticId().getKeys().getFirst().getValue() )
            .isNotEqualTo( "urn:samm:org.eclipse.esmf.test:1.0.0#TestCollection" );
   }

   @Test
   void testSubmodelCollectionInsideSubmodelListHasEntitySemanticId() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_ENTITY_LIST );
      final Submodel sm = env.getSubmodels().getFirst();
      final SubmodelElementList sml = (SubmodelElementList) sm.getSubmodelElements().getFirst();

      final List<SubmodelElement> values = sml.getValue();
      assertThat( values ).isNotEmpty();
      assertThat( values.getFirst() ).isInstanceOf( SubmodelElementCollection.class );

      final SubmodelElementCollection smc = (SubmodelElementCollection) values.getFirst();

      assertThat( smc.getIdShort() ).isNull();
      assertThat( smc.getSemanticId() ).isNotNull();
      assertThat( smc.getSemanticId().getKeys().getFirst().getValue() )
            .isEqualTo( "urn:samm:org.eclipse.esmf.test:1.0.0#TestEntity" );

      final List<Reference> supp = smc.getSupplementalSemanticIds();
      assertThat( supp == null || supp.isEmpty() ).isTrue();
   }

   @Test
   void testEntitySeeIsNormalizedToUrnIrdiAndNoFileScheme() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_ENTITY );

      assertThat( env.getSubmodels() ).hasSize( 1 );
      final Submodel sm = env.getSubmodels().getFirst();

      assertThat( sm.getSubmodelElements() ).hasSize( 1 );
      final SubmodelElement sme = sm.getSubmodelElements().getFirst();
      assertThat( sme ).isInstanceOf( SubmodelElementCollection.class );

      final SubmodelElementCollection smc = (SubmodelElementCollection) sme;

      assertThat( smc.getSemanticId() ).isNotNull();
      assertThat( smc.getSemanticId().getKeys().getFirst().getValue() )
            .isEqualTo( "urn:samm:org.eclipse.esmf.test:1.0.0#TestEntity" );

      final List<String> supp = smc.getSupplementalSemanticIds() == null
            ? List.of()
            : smc.getSupplementalSemanticIds().stream()
                  .flatMap( r -> r.getKeys().stream() )
                  .map( Key::getValue )
                  .toList();

      assertThat( supp )
            .allMatch( v -> !v.startsWith( "file:" ) && !v.matches( "^[A-Za-z]:[\\\\/].*" ) )
            .doesNotContain( "0173-1%2302-ABG854%23003" )
            .contains( "urn:irdi:0173-1%2306-AAA999%23001", "urn:irdi:0173-1%2302-ABG854%23003" );
   }

   @Test
   void testEntitySeeContainsBothIrdiUrnsEvenWithOtherSeeFromProperty() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_ENTITY );

      final SubmodelElementCollection smc = (SubmodelElementCollection) env.getSubmodels()
            .getFirst().getSubmodelElements().getFirst();

      final Set<String> supp = smc.getSupplementalSemanticIds() == null
            ? Set.of()
            : smc.getSupplementalSemanticIds().stream()
                  .flatMap( r -> r.getKeys().stream() )
                  .map( Key::getValue )
                  .collect( Collectors.toSet() );

      assertThat( supp ).contains(
            "urn:irdi:0173-1%2302-ABG854%23003",
            "urn:irdi:0173-1%2306-AAA999%23001"
      );
   }

   @Test
   void testSubmodelListSemanticIdsAndPayloadNameIdShorts() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_ENTITY_COLLECTION );

      assertThat( env.getSubmodels() ).hasSize( 1 );
      final Submodel sm = env.getSubmodels().getFirst();
      assertThat( sm.getSubmodelElements() ).hasSize( 1 );
      assertThat( sm.getSubmodelElements().getFirst() ).isInstanceOf( SubmodelElementList.class );

      final SubmodelElementList sml = (SubmodelElementList) sm.getSubmodelElements().getFirst();

      // (1) Identifier of the SML = URN of the property (not the characteristic)
      assertThat( sml.getSemanticId() ).isNotNull();
      assertThat( sml.getSemanticId().getKeys() ).isNotEmpty();
      assertThat( sml.getSemanticId().getKeys().getFirst().getValue() )
            .isEqualTo( "urn:samm:org.eclipse.esmf.test:1.0.0#testProperty" );
      assertThat( sml.getSemanticIdListElement() ).isNotNull();
      assertThat( sml.getSemanticIdListElement().getKeys().getFirst().getValue() )
            .isEqualTo( "urn:samm:org.eclipse.esmf.test:1.0.0#TestEntity" );

      assertThat( sml.getIdShort() ).isEqualTo( "testProperty" );

      assertThat( sml.getValue() ).isNotEmpty();
      assertThat( sml.getValue().getFirst() ).isInstanceOf( SubmodelElementCollection.class );
      final SubmodelElementCollection smc = (SubmodelElementCollection) sml.getValue().getFirst();

      assertThat( smc.getIdShort() ).isNull();
      assertThat( smc.getSemanticId() ).isNotNull();
      assertThat( smc.getSemanticId().getKeys().getFirst().getValue() )
            .isEqualTo( "urn:samm:org.eclipse.esmf.test:1.0.0#TestEntity" );
   }

   @Test
   void testSubmodelElementListDirectEntityChildHasNoIdShort() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_ENTITY_COLLECTION );
      final SubmodelElementList sml = (SubmodelElementList) env.getSubmodels().getFirst().getSubmodelElements().getFirst();

      assertThat( sml.getValue() )
            .singleElement()
            .satisfies( child -> assertThat( child.getIdShort() ).isNull() );
   }

   @Test
   void testSubmodelElementListDirectScalarChildHasNoIdShort() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_COLLECTION_OF_SIMPLE_TYPE );
      final SubmodelElementList sml = (SubmodelElementList) env.getSubmodels().getFirst().getSubmodelElements().getFirst();

      assertThat( sml.getValue() )
            .singleElement()
            .satisfies( child -> assertThat( child.getIdShort() ).isNull() );
   }

   @Test
   void testSubmodelElementListDirectScalarChildHasNoSemanticId() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_COLLECTION_OF_SIMPLE_TYPE );
      final SubmodelElementList sml = (SubmodelElementList) env.getSubmodels().getFirst().getSubmodelElements().getFirst();

      assertThat( sml.getSemanticId() ).isNotNull();
      assertThat( sml.getValue() )
            .singleElement()
            .satisfies( child -> assertThat( child.getSemanticId() ).isNull() );
   }

   @Test
   void testGeneratedShellHasGlobalAssetId() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_PROPERTY );

      assertThat( env.getAssetAdministrationShells().getFirst().getAssetInformation().getGlobalAssetId() )
            .isEqualTo( "urn:samm:org.eclipse.esmf.test:1.0.0#AspectWithProperty" );
   }

   @Test
   void testDataSpecificationIec61360UsesCurrentDataSpecificationReferenceAndNoShortName() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_PROPERTY );
      final ConceptDescription conceptDescription = env.getConceptDescriptions().stream()
            .filter( cd -> cd.getId().equals( "urn:samm:org.eclipse.esmf.test:1.0.0#testProperty" ) )
            .findFirst()
            .orElseThrow();

      final EmbeddedDataSpecification embeddedDataSpecification = conceptDescription.getEmbeddedDataSpecifications().getFirst();
      assertThat( embeddedDataSpecification.getDataSpecification().getKeys().getFirst().getValue() )
            .isEqualTo( "https://admin-shell.io/DataSpecificationTemplates/DataSpecificationIec61360/3" );

      final DataSpecificationIec61360 dataSpecification =
            (DataSpecificationIec61360) embeddedDataSpecification.getDataSpecificationContent();
      assertThat( dataSpecification.getShortName() ).isNullOrEmpty();
      assertThat( dataSpecification.getDefinition() ).isNotEmpty();
   }

   @Test
   void testDataSpecificationIec61360FallsBackToPreferredNameDefinitions() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_PROPERTY_WITH_PREFERRED_NAMES );
      final DataSpecificationIec61360 dataSpecification =
            (DataSpecificationIec61360) getDataSpecificationIec61360( "urn:samm:org.eclipse.esmf.test:1.0.0#testBoolean", env );

      assertThat( dataSpecification.getDefinition() )
            .extracting( AbstractLangString::getText )
            .containsOnly( "Test Boolean" );
      assertThat( dataSpecification.getDefinition() )
            .extracting( AbstractLangString::getLanguage )
            .containsExactlyInAnyOrder( "en", "de" );
   }

   @Test
   void testEnumerationValueReferencesUseConceptDescriptions() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_ENUMERATION );
      final DataSpecificationIec61360 dataSpecificationContent = (DataSpecificationIec61360) env.getConceptDescriptions().stream()
            .filter( conceptDescription -> conceptDescription.getIdShort().equals( "testProperty" ) )
            .findFirst()
            .orElseThrow()
            .getEmbeddedDataSpecifications()
            .getFirst()
            .getDataSpecificationContent();

      assertThat( dataSpecificationContent.getValueList().getValueReferencePairs() )
            .allSatisfy( pair -> assertThat( pair.getValueId().getKeys().getFirst().getType() )
                  .isEqualTo( KeyTypes.CONCEPT_DESCRIPTION ) );
   }

   @Test
   void testCollectionTemplateElementHasCardinalityQualifier() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_ENTITY_LIST );
      final SubmodelElement element = env.getSubmodels().getFirst().getSubmodelElements().getFirst();

      assertThat( qualifierValue( element, AspectModelAasVisitor.CARDINALITY_QUALIFIER_TYPE ) )
            .isEqualTo( "OneToMany" );
   }

   @Test
   void testExampleValueIsUsedAsTemplateValueAndQualifier() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( TestAspect.ASPECT_WITH_ENTITY_LIST );
      final SubmodelElementCollection smc = (SubmodelElementCollection) ( (SubmodelElementList) env.getSubmodels()
            .getFirst()
            .getSubmodelElements()
            .getFirst() )
                  .getValue()
                  .getFirst();
      final Property testString = (Property) smc.getValue().stream()
            .filter( element -> element.getIdShort().equals( "testString" ) )
            .findFirst()
            .orElseThrow();

      assertThat( testString.getValue() ).isEqualTo( "Example Value Test" );
      assertThat( qualifierValue( testString, AspectModelAasVisitor.EXAMPLE_VALUE_QUALIFIER_TYPE ) )
            .isEqualTo( "Example Value Test" );
   }

   @Test
   void testBinaryDataTypesKeepTheirXsdType() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( loadAspectWithBinaryExampleValues() );
      final Submodel submodel = env.getSubmodels().getFirst();

      assertThat( propertyByIdShort( submodel, "base64BinaryProperty" ).getValueType() ).isEqualTo( DataTypeDefXsd.BASE64BINARY );
      assertThat( propertyByIdShort( submodel, "hexBinaryProperty" ).getValueType() ).isEqualTo( DataTypeDefXsd.HEX_BINARY );
      assertThat( iec61360DataType( env, "base64BinaryProperty" ) ).isEqualTo( DataTypeIec61360.BLOB );
      assertThat( iec61360DataType( env, "hexBinaryProperty" ) ).isEqualTo( DataTypeIec61360.BLOB );
   }

   @Test
   void testBinaryExampleValuesAreWrittenInTheirLexicalForm() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( loadAspectWithBinaryExampleValues() );
      final Submodel submodel = env.getSubmodels().getFirst();
      final Property base64Binary = propertyByIdShort( submodel, "base64BinaryProperty" );
      final Property hexBinary = propertyByIdShort( submodel, "hexBinaryProperty" );

      assertThat( base64Binary.getValue() ).isEqualTo( "SGVsbG8=" );
      assertThat( qualifierValue( base64Binary, AspectModelAasVisitor.EXAMPLE_VALUE_QUALIFIER_TYPE ) ).isEqualTo( "SGVsbG8=" );
      assertThat( hexBinary.getValue() ).isEqualTo( "48656C6C6F" );
      assertThat( qualifierValue( hexBinary, AspectModelAasVisitor.EXAMPLE_VALUE_QUALIFIER_TYPE ) ).isEqualTo( "48656C6C6F" );
   }

   @Test
   void testBinaryDataTypesSurviveTheRoundtrip() throws DeserializationException {
      final Environment env = getAssetAdministrationShellFromAspect( loadAspectWithBinaryExampleValues() );
      final Aspect aspect = AasToAspectModelGenerator.fromEnvironment( env ).generate()
            .map( AspectArtifact::getContent )
            .findFirst()
            .orElseThrow();

      assertThat( dataTypeOf( aspect, "base64BinaryProperty" ) ).contains( SammType.BASE64_BINARY );
      assertThat( dataTypeOf( aspect, "hexBinaryProperty" ) ).contains( SammType.HEX_BINARY );
   }

   private Aspect loadAspectWithBinaryExampleValues() {
      final InputStream input = AspectModelAasGeneratorTest.class.getClassLoader()
            .getResourceAsStream( "AspectWithBinaryExampleValues.ttl" );
      return new AspectModelLoader().load( input, URI.create( "urn:samm:org.eclipse.esmf.test:1.0.0#AspectWithBinaryExampleValues" ) )
            .aspect();
   }

   private Optional<org.eclipse.esmf.metamodel.Type> dataTypeOf( final Aspect aspect, final String propertyName ) {
      return aspect.getProperties().stream()
            .filter( property -> property.getName().equals( propertyName ) )
            .findFirst()
            .flatMap( org.eclipse.esmf.metamodel.Property::getCharacteristic )
            .flatMap( Characteristic::getDataType );
   }

   private Property propertyByIdShort( final Submodel submodel, final String idShort ) {
      return submodel.getSubmodelElements().stream()
            .filter( element -> element.getIdShort().equals( idShort ) )
            .map( Property.class::cast )
            .findFirst()
            .orElseThrow();
   }

   private DataTypeIec61360 iec61360DataType( final Environment env, final String idShort ) {
      return env.getConceptDescriptions().stream()
            .filter( conceptDescription -> idShort.equals( conceptDescription.getIdShort() ) )
            .flatMap( conceptDescription -> conceptDescription.getEmbeddedDataSpecifications().stream() )
            .map( EmbeddedDataSpecification::getDataSpecificationContent )
            .map( DataSpecificationIec61360.class::cast )
            .map( DataSpecificationIec61360::getDataType )
            .findFirst()
            .orElseThrow();
   }

   private void checkDataSpecificationIec61360( final Set<String> semanticIds, final Environment env ) {
      semanticIds.forEach( semanticId -> getDataSpecificationIec61360( semanticId, env ) );
   }

   private String qualifierValue( final SubmodelElement element, final String type ) {
      return element.getQualifiers().stream()
            .filter( qualifier -> qualifier.getType().equals( type ) )
            .map( Qualifier::getValue )
            .findFirst()
            .orElseThrow();
   }

   private DataSpecificationContent getDataSpecificationIec61360( final String semanticId, final Environment env ) {
      final List<ConceptDescription> filteredConceptDescriptions =
            env.getConceptDescriptions().stream()
                  .filter( conceptDescription -> conceptDescription.getId().equals( semanticId ) )
                  .toList();
      assertThat( filteredConceptDescriptions ).hasSize( 1 );

      final List<EmbeddedDataSpecification> embeddedDataSpecifications = filteredConceptDescriptions.getFirst()
            .getEmbeddedDataSpecifications();
      assertThat( embeddedDataSpecifications ).hasSize( 1 );

      assertThat( embeddedDataSpecifications ).as( "There is no EmbeddedDataSpecification" ).isNotEmpty();
      return embeddedDataSpecifications.stream().findFirst().get().getDataSpecificationContent();
   }

   private byte[] getContentFromAspectWithData( final TestAspect testAspect, final String data ) {
      final Aspect aspect = TestResources.load( testAspect ).aspect();
      final JsonNode aspectData = new JsonMapper().readTree( data );
      final AasGenerationConfig config = AasGenerationConfigBuilder.builder()
            .format( AasFileFormat.XML )
            .aspectData( aspectData )
            .build();
      return new AspectModelAasGenerator( aspect, config ).getContent();
   }

   private Environment getAssetAdministrationShellFromAspect( final TestAspect testAspect ) throws DeserializationException {
      return getAssetAdministrationShellFromAspect( TestResources.load( testAspect ).aspect() );
   }

   private Environment getAssetAdministrationShellFromAspect( final Aspect aspect ) throws DeserializationException {
      final AasGenerationConfig config = AasGenerationConfigBuilder.builder()
            .format( AasFileFormat.XML )
            .build();
      return loadAasx( new AspectModelAasGenerator( aspect, config ).getContent() );
   }

   private Environment getAssetAdministrationShellFromAspectWithData( final TestAspect testAspect ) throws DeserializationException {
      return getAssetAdministrationShellFromAspectWithData( testAspect, List.of() );
   }

   private Environment getAssetAdministrationShellFromAspectWithData( final TestAspect testAspect,
         final List<PropertyMapper<?>> propertyMappers ) throws DeserializationException {
      final Aspect aspect = TestResources.load( testAspect ).aspect();
      final Try<JsonNode> payload = TestResources.loadPayload( testAspect );
      final JsonNode aspectData = payload.getOrElseThrow( () -> new RuntimeException( payload.getCause() ) );
      final AasGenerationConfig config = AasGenerationConfigBuilder.builder()
            .format( AasFileFormat.XML )
            .propertyMappers( propertyMappers )
            .aspectData( aspectData )
            .build();
      return loadAasx( new AspectModelAasGenerator( aspect, config ).getContent() );
   }

   private String aspectToAasXml( final TestAspect testAspect ) {
      final Aspect aspect = TestResources.load( testAspect ).aspect();
      final AasGenerationConfig config = AasGenerationConfigBuilder.builder()
            .format( AasFileFormat.XML )
            .build();
      return new String( new AspectModelAasGenerator( aspect, config ).getContent(), StandardCharsets.UTF_8 );
   }

   private void validate( final ByteArrayInputStream xmlStream ) {
      try {
         final SchemaFactory factory = SchemaFactory.newInstance( XMLConstants.W3C_XML_SCHEMA_NS_URI );
         final Schema schema = factory.newSchema( new StreamSource( getClass().getResourceAsStream( XML_XSD_AAS_SCHEMA_LOCATION ) ) );
         final Validator validator = schema.newValidator();
         validator.validate( new StreamSource( xmlStream ), null );
      } catch ( final SAXException | IOException e ) {
         fail( e );
      }
   }

   private Environment loadAasx( final ByteArrayInputStream byteStream ) throws DeserializationException {
      final XmlDeserializer deserializer = new XmlDeserializer();
      return deserializer.read( byteStream );
   }

   private Environment loadAasx( final byte[] data ) throws DeserializationException {
      final XmlDeserializer deserializer = new XmlDeserializer();
      return deserializer.read( new ByteArrayInputStream( data ) );
   }

}

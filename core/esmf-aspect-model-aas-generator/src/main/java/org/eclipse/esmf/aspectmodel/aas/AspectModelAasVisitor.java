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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import org.eclipse.esmf.aspectmodel.loader.MetaModelBaseAttributes;
import org.eclipse.esmf.aspectmodel.visitor.AspectVisitor;
import org.eclipse.esmf.metamodel.Aspect;
import org.eclipse.esmf.metamodel.Characteristic;
import org.eclipse.esmf.metamodel.CollectionValue;
import org.eclipse.esmf.metamodel.Entity;
import org.eclipse.esmf.metamodel.EntityInstance;
import org.eclipse.esmf.metamodel.ModelElement;
import org.eclipse.esmf.metamodel.Property;
import org.eclipse.esmf.metamodel.ScalarValue;
import org.eclipse.esmf.metamodel.Type;
import org.eclipse.esmf.metamodel.characteristic.Code;
import org.eclipse.esmf.metamodel.characteristic.Collection;
import org.eclipse.esmf.metamodel.characteristic.Duration;
import org.eclipse.esmf.metamodel.characteristic.Either;
import org.eclipse.esmf.metamodel.characteristic.Enumeration;
import org.eclipse.esmf.metamodel.characteristic.Measurement;
import org.eclipse.esmf.metamodel.characteristic.Quantifiable;
import org.eclipse.esmf.metamodel.characteristic.SingleEntity;
import org.eclipse.esmf.metamodel.characteristic.SortedSet;
import org.eclipse.esmf.metamodel.characteristic.State;
import org.eclipse.esmf.metamodel.characteristic.StructuredValue;
import org.eclipse.esmf.metamodel.characteristic.Trait;
import org.eclipse.esmf.metamodel.datatype.LangString;
import org.eclipse.esmf.metamodel.datatype.RdfDatatypeUris;

import com.google.common.collect.ImmutableMap;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.ResourceFactory;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.XSD;
import org.eclipse.digitaltwin.aas4j.v3.model.AasSubmodelElements;
import org.eclipse.digitaltwin.aas4j.v3.model.AssetAdministrationShell;
import org.eclipse.digitaltwin.aas4j.v3.model.ConceptDescription;
import org.eclipse.digitaltwin.aas4j.v3.model.DataSpecificationIec61360;
import org.eclipse.digitaltwin.aas4j.v3.model.DataTypeDefXsd;
import org.eclipse.digitaltwin.aas4j.v3.model.DataTypeIec61360;
import org.eclipse.digitaltwin.aas4j.v3.model.EmbeddedDataSpecification;
import org.eclipse.digitaltwin.aas4j.v3.model.Environment;
import org.eclipse.digitaltwin.aas4j.v3.model.Key;
import org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.LangStringDefinitionTypeIec61360;
import org.eclipse.digitaltwin.aas4j.v3.model.LangStringPreferredNameTypeIec61360;
import org.eclipse.digitaltwin.aas4j.v3.model.ModellingKind;
import org.eclipse.digitaltwin.aas4j.v3.model.Operation;
import org.eclipse.digitaltwin.aas4j.v3.model.OperationVariable;
import org.eclipse.digitaltwin.aas4j.v3.model.Qualifier;
import org.eclipse.digitaltwin.aas4j.v3.model.QualifierKind;
import org.eclipse.digitaltwin.aas4j.v3.model.Reference;
import org.eclipse.digitaltwin.aas4j.v3.model.ReferenceTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElement;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElementCollection;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElementList;
import org.eclipse.digitaltwin.aas4j.v3.model.ValueList;
import org.eclipse.digitaltwin.aas4j.v3.model.ValueReferencePair;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultAdministrativeInformation;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultAssetAdministrationShell;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultAssetInformation;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultConceptDescription;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultDataSpecificationIec61360;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultEmbeddedDataSpecification;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultEnvironment;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultKey;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultOperation;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultOperationVariable;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProperty;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultQualifier;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultReference;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodel;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelElementCollection;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelElementList;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultValueList;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultValueReferencePair;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.node.ArrayNode;

public class AspectModelAasVisitor implements AspectVisitor<Environment, Context> {
   private static final Logger LOG = LoggerFactory.getLogger( AspectModelAasVisitor.class );
   private static final ValueSerializer VALUE_SERIALIZER = new ValueSerializer();

   public static final String ADMIN_SHELL_NAME = "defaultAdminShell";
   public static final String DEFAULT_LOCALE = "en";
   public static final String CONCEPT_DESCRIPTION_CATEGORY = "APPLICATION_CLASS";
   public static final String ALLOWS_ENUMERATION_VALUE_REGEX = "[^a-zA-Z0-9-_]";
   public static final String CONCEPT_DESCRIPTION_DATA_SPECIFICATION_URL =
         "https://admin-shell.io/DataSpecificationTemplates/DataSpecificationIec61360/3";
   public static final String CARDINALITY_QUALIFIER_TYPE = "SMT/Cardinality";
   public static final String CARDINALITY_QUALIFIER_SEMANTIC_ID =
         "https://admin-shell.io/SubmodelTemplates/Cardinality/1/0";
   public static final String EXAMPLE_VALUE_QUALIFIER_TYPE = "SMT/ExampleValue";

   private static final Pattern IRDI_BARE_PATTERN = Pattern.compile(
         "^\\d{4}-\\d+(?:%23\\d{2}|#\\d{2})-[A-Za-z0-9-]+(?:%23\\d{3}|#\\d{3})$"
   );

   /**
    * Maps Aspect types to DataTypeIEC61360 Schema types, with no explicit mapping defaulting to string
    */
   private static final Map<Resource, DataTypeIec61360> TYPE_MAP =
         ImmutableMap.<Resource, DataTypeIec61360>builder()
               .put( XSD.xboolean, DataTypeIec61360.BOOLEAN )
               .put( XSD.decimal, DataTypeIec61360.REAL_MEASURE )
               .put( XSD.integer, DataTypeIec61360.INTEGER_MEASURE )
               .put( XSD.xfloat, DataTypeIec61360.REAL_MEASURE )
               .put( XSD.xdouble, DataTypeIec61360.REAL_MEASURE )
               .put( XSD.xbyte, DataTypeIec61360.INTEGER_COUNT )
               .put( XSD.xshort, DataTypeIec61360.INTEGER_COUNT )
               .put( XSD.xint, DataTypeIec61360.INTEGER_COUNT )
               .put( XSD.xlong, DataTypeIec61360.INTEGER_COUNT )
               .put( XSD.unsignedByte, DataTypeIec61360.INTEGER_COUNT )
               .put( XSD.unsignedShort, DataTypeIec61360.INTEGER_COUNT )
               .put( XSD.unsignedInt, DataTypeIec61360.INTEGER_COUNT )
               .put( XSD.unsignedLong, DataTypeIec61360.INTEGER_COUNT )
               .put( XSD.positiveInteger, DataTypeIec61360.INTEGER_COUNT )
               .put( XSD.nonPositiveInteger, DataTypeIec61360.INTEGER_COUNT )
               .put( XSD.negativeInteger, DataTypeIec61360.INTEGER_COUNT )
               .put( XSD.nonNegativeInteger, DataTypeIec61360.INTEGER_COUNT )
               .put( RDF.langString, DataTypeIec61360.STRING )
               .put( XSD.base64Binary, DataTypeIec61360.BLOB )
               .put( XSD.hexBinary, DataTypeIec61360.BLOB )
               .build();

   interface SubmodelElementBuilder {
      SubmodelElement build( Property property );
   }

   private final Set<Property> recursiveProperty = new HashSet<>();

   private static final DefaultPropertyMapper DEFAULT_MAPPER = new DefaultPropertyMapper();

   private final List<PropertyMapper<?>> customPropertyMappers = new ArrayList<>();

   public AspectModelAasVisitor withPropertyMapper( final PropertyMapper<?> propertyMapper ) {
      customPropertyMappers.add( propertyMapper );

      return this;
   }

   @SuppressWarnings( "unchecked" )
   protected <T extends SubmodelElement> PropertyMapper<T> findPropertyMapper( final Property property ) {
      return this.<T>tryFindPropertyMapper( property ).orElse( (PropertyMapper<T>) DEFAULT_MAPPER );
   }

   @SuppressWarnings( "unchecked" )
   protected <T extends SubmodelElement> Optional<PropertyMapper<T>> tryFindPropertyMapper( final Property property ) {
      return getCustomPropertyMappers().stream()
            .filter( mapper -> mapper.canHandle( property ) )
            .map( mapper -> (PropertyMapper<T>) mapper )
            .findFirst();
   }

   protected List<PropertyMapper<?>> getCustomPropertyMappers() {
      return customPropertyMappers.stream().sorted().toList();
   }

   @Override
   public Environment visitBase( final ModelElement base, final Context context ) {
      return context.getEnvironment();
   }

   protected List<Reference> buildGlobalReferenceForSeeReferences( final ModelElement modelElement ) {
      return modelElement.getSee().stream()
            .map( this::normalizeSee )
            .flatMap( Optional::stream )
            .map( normalized -> (Reference) new DefaultReference.Builder()
                  .type( ReferenceTypes.EXTERNAL_REFERENCE )
                  .keys( new DefaultKey.Builder()
                        .type( KeyTypes.GLOBAL_REFERENCE )
                        .value( normalized )
                        .build() )
                  .build() )
            .toList();
   }

   private Optional<String> normalizeSee( final String seeReference ) {
      if ( seeReference == null ) {
         return Optional.empty();
      }

      final String trimmed = seeReference.trim();
      if ( trimmed.isEmpty() ) {
         return Optional.empty();
      }

      if ( trimmed.startsWith( "urn:" ) ) {
         return Optional.of( trimmed );
      }

      if ( trimmed.startsWith( "file:" ) || trimmed.matches( "^[A-Za-z]:[\\\\/].*" ) ) {
         final String tail = lastPathSegment( trimmed );
         if ( IRDI_BARE_PATTERN.matcher( tail ).matches() ) {
            final String encoded = tail.replace( "#", "%23" );
            return Optional.of( "urn:irdi:" + encoded );
         }
         LOG.warn( "Ignoring local-path SEE reference: {}", trimmed );
         return Optional.empty();
      }

      if ( IRDI_BARE_PATTERN.matcher( trimmed ).matches() ) {
         final String encoded = trimmed.replace( "#", "%23" );
         return Optional.of( "urn:irdi:" + encoded );
      }

      if ( trimmed.startsWith( "http://" ) || trimmed.startsWith( "https://" ) ) {
         return Optional.of( trimmed );
      }

      LOG.warn( "SEE reference has suspicious format (neither urn/http/https nor IRDI): {}", trimmed );
      return Optional.of( trimmed );
   }

   private static String lastPathSegment( final String uri ) {
      final int idx = Math.max( uri.lastIndexOf( '/' ), uri.lastIndexOf( '\\' ) );
      return ( idx >= 0 && idx < uri.length() - 1 ) ? uri.substring( idx + 1 ) : uri;
   }

   private List<Reference> updateGlobalReferenceWithSeeReferences( final SubmodelElement submodelElement,
         final ModelElement modelElement ) {
      final List<Reference> newReferences = buildGlobalReferenceForSeeReferences( modelElement );
      final List<Reference> supplementalSemanticIds = submodelElement.getSupplementalSemanticIds();
      if ( supplementalSemanticIds == null ) {
         return newReferences;
      }
      return CollectionUtils.union( supplementalSemanticIds, newReferences ).stream().distinct().toList();
   }

   @Override
   public Environment visitAspect( final Aspect aspect, final Context context ) {
      final Context usedContext = Optional.ofNullable( context ).orElseGet( () -> {
         final Submodel submodel = new DefaultSubmodel.Builder().build();
         final Environment environment = new DefaultEnvironment.Builder().submodels( Collections.singletonList( submodel ) ).build();
         final Context result = new Context( environment, submodel );
         result.setEnvironment( environment );
         return result;
      } );

      final String submodelId = aspect.urn().getUrn().toString() + "/submodel";

      final Submodel submodel = usedContext.getSubmodel();
      submodel.setIdShort( AasIdShort.from( aspect.getName() ) );
      submodel.setId( submodelId );
      submodel.setSemanticId( buildAspectReferenceToGlobalReference( aspect ) );
      submodel.setSupplementalSemanticIds( buildGlobalReferenceForSeeReferences( aspect ) );
      submodel.setDescription( LangStringMapper.TEXT.map( aspect.getDescriptions() ) );
      submodel.setKind( usedContext.getModelingKind() );
      submodel.setAdministration( new DefaultAdministrativeInformation.Builder().build() );

      createConceptDescription( aspect, usedContext );

      final AssetAdministrationShell administrationShell =
            new DefaultAssetAdministrationShell.Builder()
                  .id( DEFAULT_MAPPER.determineIdentifierFor( aspect ) )
                  .idShort( ADMIN_SHELL_NAME )
                  .description( LangStringMapper.TEXT.createLangString( ADMIN_SHELL_NAME, "en" ) )
                  .administration( new DefaultAdministrativeInformation.Builder().build() )
                  .assetInformation( new DefaultAssetInformation.Builder()
                        .assetKind( usedContext.getAssetKind() )
                        .globalAssetId( DEFAULT_MAPPER.determineIdentifierFor( aspect ) )
                        .build() )
                  .submodels( buildReferenceForSubmodel( submodelId ) )
                  .build();
      usedContext.getEnvironment()
            .setAssetAdministrationShells( Collections.singletonList( administrationShell ) );

      usedContext.appendToSubModelElements( visitProperties( aspect.getProperties(), usedContext ) );
      usedContext.appendToSubModelElements( visitOperations( aspect.getOperations(), usedContext ) );

      return usedContext.getEnvironment();
   }

   private List<SubmodelElement> visitOperations(
         final List<org.eclipse.esmf.metamodel.Operation> elements, final Context context ) {
      return elements.stream().map( element -> mapText( element, context ) ).collect( Collectors.toList() );
   }

   private List<SubmodelElement> visitProperties( final List<Property> elements, final Context context ) {
      return elements.stream().map( element -> mapText( element, context ) )
            .filter( Optional::isPresent )
            .map( Optional::get )
            .collect( Collectors.toList() );
   }

   private Optional<SubmodelElement> mapText( final Property property, final Context context ) {
      final Optional<SubmodelElement> defaultResultForProperty = context.getSubmodel()
            .getSubmodelElements().stream()
            .filter( submodelElement -> submodelElement.getIdShort().equals( property.getName() ) )
            .findFirst();
      if ( recursiveProperty.contains( property ) ) {
         // The guard checks for recursion in properties. If a recursion happens, the respective
         // property will be excluded from generation.
         recursiveProperty.remove( property );
         if ( property.isOptional() ) {
            LOG.warn( "Having a recursive Property {} which is optional. Will be excluded from AAS mapping.", property.urn() );
            return defaultResultForProperty;
         } else {
            LOG.error(
                  "Having a recursive property: {} which is not optional is not valid. Check the model. Property will be excluded from "
                        + "AAS mapping.",
                  property.urn() );
         }
         return defaultResultForProperty;
      }
      recursiveProperty.add( property );

      if ( property.getCharacteristic().isEmpty() || property.isAbstract() ) {
         LOG.warn( "Having an abstract property. Will be excluded from AAS mapping." );
         return Optional.empty();
      }

      // Characteristic defines how the property is mapped to SubmodelElement
      final Characteristic characteristic = property.getCharacteristic().get();

      context.setProperty( property );
      characteristic.accept( this, context );
      final SubmodelElement element = context.getPropertyResult();
      element.setSupplementalSemanticIds( updateGlobalReferenceWithSeeReferences( element, property ) );

      if ( !property.getPayloadName().isEmpty() ) {
         element.setIdShort( AasIdShort.from( property.getPayloadName() ) );
      }
      addTemplateQualifiers( element, property, characteristic, context );

      recursiveProperty.remove( property );

      return Optional.of( element );
   }

   private SubmodelElement decideOnMapping( final Property property, final Context context ) {
      if ( property.getCharacteristic().flatMap( Characteristic::getDataType ).isEmpty() ) {
         return new DefaultProperty.Builder().build();
      }

      final Type type = property.getCharacteristic().get().getDataType().orElseThrow();
      return decideOnMapping( type, property, context );
   }

   private SubmodelElement decideOnMapping( final Type type, final Property property, final Context context ) {
      return type instanceof Entity
            ? mapToAasSubModelElementCollection( (Entity) type, property, context )
            : findPropertyMapper( property ).mapToAasProperty( type, property, context );
   }

   private SubmodelElementCollection mapToAasSubModelElementCollection( final Entity entity, final Property property,
         final Context context ) {
      final List<SubmodelElement> submodelElements = visitProperties( entity.getAllProperties(), context );
      return new DefaultSubmodelElementCollection.Builder()
            .idShort( AasIdShort.from( entity.getName() ) )
            .displayName( LangStringMapper.NAME.map( property.getPreferredNames() ) )
            .description( LangStringMapper.TEXT.map( property.getDescriptions() ) )
            .value( submodelElements )
            .supplementalSemanticIds( buildGlobalReferenceForSeeReferences( entity ) )
            .semanticId( buildReferenceForCollection( DEFAULT_MAPPER.determineIdentifierFor( entity ) ) )
            .build();
   }

   private void addTemplateQualifiers( final SubmodelElement element, final Property property, final Characteristic characteristic,
         final Context context ) {
      if ( !ModellingKind.TEMPLATE.equals( context.getModelingKind() ) ) {
         return;
      }

      final List<Qualifier> qualifiers = new ArrayList<>( Optional.ofNullable( element.getQualifiers() ).orElseGet( List::of ) );
      addQualifierIfAbsent( qualifiers, buildCardinalityQualifier( property, characteristic ) );
      context.getExampleValue()
            .map( this::buildExampleValueQualifier )
            .ifPresent( qualifier -> addQualifierIfAbsent( qualifiers, qualifier ) );

      if ( !qualifiers.isEmpty() ) {
         element.setQualifiers( qualifiers );
      }
   }

   private void addQualifierIfAbsent( final List<Qualifier> qualifiers, final Qualifier qualifier ) {
      if ( qualifiers.stream().noneMatch( current -> qualifier.getType().equals( current.getType() ) ) ) {
         qualifiers.add( qualifier );
      }
   }

   private Qualifier buildCardinalityQualifier( final Property property, final Characteristic characteristic ) {
      final String value;
      if ( characteristic instanceof Collection ) {
         value = property.isOptional() ? "ZeroToMany" : "OneToMany";
      } else {
         value = property.isOptional() ? "ZeroToOne" : "One";
      }

      final DefaultQualifier qualifier = new DefaultQualifier();
      qualifier.setKind( QualifierKind.TEMPLATE_QUALIFIER );
      qualifier.setSemanticId( buildReferenceForSeeElement( CARDINALITY_QUALIFIER_SEMANTIC_ID ) );
      qualifier.setType( CARDINALITY_QUALIFIER_TYPE );
      qualifier.setValueType( DataTypeDefXsd.STRING );
      qualifier.setValue( value );
      return qualifier;
   }

   private Qualifier buildExampleValueQualifier( final String value ) {
      final DefaultQualifier qualifier = new DefaultQualifier();
      qualifier.setKind( QualifierKind.TEMPLATE_QUALIFIER );
      qualifier.setType( EXAMPLE_VALUE_QUALIFIER_TYPE );
      qualifier.setValueType( DataTypeDefXsd.STRING );
      qualifier.setValue( value );
      return qualifier;
   }

   private Operation mapText( final org.eclipse.esmf.metamodel.Operation operation, final Context context ) {
      createConceptDescription( operation, context );
      return new DefaultOperation.Builder()
            .displayName( LangStringMapper.NAME.map( operation.getPreferredNames() ) )
            .description( LangStringMapper.TEXT.map( operation.getDescriptions() ) )
            .semanticId( buildReferenceToOperation( operation ) )
            .idShort( AasIdShort.from( operation.getName() ) )
            .inputVariables( operation.getInput().stream()
                  .map( input -> mapOperationVariable( input, context ) )
                  .collect( Collectors.toList() ) )
            .outputVariables( operation.getOutput().stream()
                  .map( output -> mapOperationVariable( output, context ) )
                  .collect( Collectors.toList() ) )
            .supplementalSemanticIds( buildGlobalReferenceForSeeReferences( operation ) )
            .build();
   }

   private Reference buildReferenceToOperation( final org.eclipse.esmf.metamodel.Operation operation ) {
      final Key key = new DefaultKey.Builder()
            .type( KeyTypes.GLOBAL_REFERENCE )
            .value( DEFAULT_MAPPER.determineIdentifierFor( operation ) )
            .build();
      return new DefaultReference.Builder().type( ReferenceTypes.EXTERNAL_REFERENCE ).keys( key ).build();
   }

   private OperationVariable mapOperationVariable( final Property property, final Context context ) {
      return new DefaultOperationVariable.Builder().value( mapText( property, context ).orElseThrow() ).build();
   }

   private Reference buildReferenceToEnumValue( final Enumeration enumeration, final String value ) {
      final String updatedValue;
      try {
         updatedValue = !value.matches( ALLOWS_ENUMERATION_VALUE_REGEX ) ? transformEnumerationValue( value ) : value;
      } catch ( final NoSuchAlgorithmException e ) {
         throw new IllegalStateException( e );
      }
      final Key key = new DefaultKey.Builder()
            .type( KeyTypes.CONCEPT_DESCRIPTION )
            .value( DEFAULT_MAPPER.determineIdentifierFor( enumeration ) + ":" + updatedValue )
            .build();
      return new DefaultReference.Builder().type( ReferenceTypes.MODEL_REFERENCE ).keys( key ).build();
   }

   private Reference buildAspectReferenceToGlobalReference( final Aspect aspect ) {
      final Key key = new DefaultKey.Builder()
            .type( KeyTypes.GLOBAL_REFERENCE )
            .value( DEFAULT_MAPPER.determineIdentifierFor( aspect ) )
            .build();
      return new DefaultReference.Builder().type( ReferenceTypes.EXTERNAL_REFERENCE ).keys( key ).build();
   }

   private Reference buildReferenceForSeeElement( final String seeReference ) {
      final Key key = new DefaultKey.Builder()
            .type( KeyTypes.GLOBAL_REFERENCE )
            .value( seeReference )
            .build();
      return new DefaultReference.Builder()
            .type( ReferenceTypes.EXTERNAL_REFERENCE )
            .keys( key )
            .build();
   }

   private Reference buildReferenceForSubmodel( final String submodelId ) {
      final Key key = new DefaultKey.Builder()
            .type( KeyTypes.SUBMODEL )
            .value( submodelId )
            .build();
      return new DefaultReference.Builder()
            .type( ReferenceTypes.MODEL_REFERENCE )
            .keys( key )
            .build();
   }

   private Reference buildReferenceForCollection( final String submodelId ) {
      final Key key = new DefaultKey.Builder()
            .type( KeyTypes.GLOBAL_REFERENCE )
            .value( submodelId )
            .build();
      return new DefaultReference.Builder()
            .type( ReferenceTypes.EXTERNAL_REFERENCE )
            .keys( key )
            .build();
   }

   private void createConceptDescription( final Property property, final Context context ) {
      if ( property.getCharacteristic().isEmpty() ) {
         return;
      }
      // check if the concept description is already created. If not create a new one.
      if ( !context.hasEnvironmentConceptDescription( property.urn().toString() ) ) {
         final ConceptDescription conceptDescription =
               new DefaultConceptDescription.Builder()
                     .idShort( AasIdShort.from( property.getName() ) )
                     .displayName( LangStringMapper.NAME.map( property.getPreferredNames() ) )
                     .embeddedDataSpecifications( extractEmbeddedDataSpecification( property ) )
                     .id( DEFAULT_MAPPER.determineIdentifierFor( property ) )
                     .build();
         context.getEnvironment().getConceptDescriptions().add( conceptDescription );
      }
   }

   private void createConceptDescription( final org.eclipse.esmf.metamodel.Operation operation, final Context context ) {
      // check if the concept description is already created. If not create a new one.
      if ( !context.hasEnvironmentConceptDescription( operation.urn().toString() ) ) {
         final ConceptDescription conceptDescription =
               new DefaultConceptDescription.Builder()
                     .idShort( AasIdShort.from( operation.getName() ) )
                     .displayName( LangStringMapper.NAME.map( operation.getPreferredNames() ) )
                     .embeddedDataSpecifications( extractEmbeddedDataSpecification( operation ) )
                     .id( DEFAULT_MAPPER.determineIdentifierFor( operation ) )
                     .build();
         context.getEnvironment().getConceptDescriptions().add( conceptDescription );
      }
   }

   private void createConceptDescription( final Aspect aspect, final Context context ) {
      // check if the concept description is already created. If not create a new one.
      if ( !context.hasEnvironmentConceptDescription( aspect.urn().toString() ) ) {
         final ConceptDescription conceptDescription =
               new DefaultConceptDescription.Builder()
                     .idShort( AasIdShort.from( aspect.getName() ) )
                     .displayName( LangStringMapper.NAME.map( aspect.getPreferredNames() ) )
                     .embeddedDataSpecifications( extractEmbeddedDataSpecification( aspect ) )
                     .id( DEFAULT_MAPPER.determineIdentifierFor( aspect ) )
                     .description( LangStringMapper.TEXT.map( aspect.getDescriptions() ) )
                     .category( CONCEPT_DESCRIPTION_CATEGORY )
                     .build();
         context.getEnvironment().getConceptDescriptions().add( conceptDescription );
      }
   }

   private EmbeddedDataSpecification extractEmbeddedDataSpecification( final Property property ) {
      return new DefaultEmbeddedDataSpecification.Builder()
            .dataSpecification( buildReferenceForSeeElement( CONCEPT_DESCRIPTION_DATA_SPECIFICATION_URL ) )
            .dataSpecificationContent( extractDataSpecificationContent( property ) )
            .build();
   }

   private EmbeddedDataSpecification extractEmbeddedDataSpecification( final org.eclipse.esmf.metamodel.Operation operation ) {
      return new DefaultEmbeddedDataSpecification.Builder()
            .dataSpecification( buildReferenceForSeeElement( CONCEPT_DESCRIPTION_DATA_SPECIFICATION_URL ) )
            .dataSpecificationContent( extractDataSpecificationContent( operation ) )
            .build();
   }

   private EmbeddedDataSpecification extractEmbeddedDataSpecification( final Aspect aspect ) {
      return new DefaultEmbeddedDataSpecification.Builder()
            .dataSpecification( buildReferenceForSeeElement( CONCEPT_DESCRIPTION_DATA_SPECIFICATION_URL ) )
            .dataSpecificationContent( extractDataSpecificationContent( aspect ) )
            .build();
   }

   private DataSpecificationIec61360 extractDataSpecificationContent( final Property property ) {
      final List<LangStringDefinitionTypeIec61360> definitionsProperty = property.getDescriptions().stream()
            .map( LangStringMapper.DEFINITION::map ).toList();

      final List<LangStringPreferredNameTypeIec61360> preferredNames = property.getPreferredNames().isEmpty()
            ? Collections.singletonList( LangStringMapper.PREFERRED_NAME.createLangString( property.getName(), DEFAULT_LOCALE ) )
            : property.getPreferredNames().stream().map( LangStringMapper.PREFERRED_NAME::map ).collect( Collectors.toList() );

      return new DefaultDataSpecificationIec61360.Builder()
            .definition( definitions( definitionsProperty, property.getPreferredNames(), property.getName() ) )
            .preferredName( preferredNames )
            .dataType( mapCharacteristicIec61360DataType( property.getCharacteristic() ) )
            .build();
   }

   private DataSpecificationIec61360 extractDataSpecificationContent( final org.eclipse.esmf.metamodel.Operation operation ) {
      final List<LangStringPreferredNameTypeIec61360> preferredNames = operation.getPreferredNames().isEmpty()
            ? Collections.singletonList( LangStringMapper.PREFERRED_NAME.createLangString( operation.getName(), DEFAULT_LOCALE ) )
            : operation.getPreferredNames().stream().map( LangStringMapper.PREFERRED_NAME::map ).collect( Collectors.toList() );

      return new DefaultDataSpecificationIec61360.Builder()
            .definition( definitions(
                  operation.getDescriptions().stream().map( LangStringMapper.DEFINITION::map ).collect( Collectors.toList() ),
                  operation.getPreferredNames(), operation.getName() ) )
            .preferredName( preferredNames )
            .build();
   }

   private DataSpecificationIec61360 extractDataSpecificationContent( final Aspect aspect ) {
      final List<LangStringPreferredNameTypeIec61360> preferredNames = aspect.getPreferredNames().isEmpty()
            ? Collections.singletonList( LangStringMapper.PREFERRED_NAME.createLangString( aspect.getName(), DEFAULT_LOCALE ) )
            : aspect.getPreferredNames().stream().map( LangStringMapper.PREFERRED_NAME::map ).collect( Collectors.toList() );

      return new DefaultDataSpecificationIec61360.Builder()
            .definition( definitions(
                  aspect.getDescriptions().stream().map( LangStringMapper.DEFINITION::map ).collect( Collectors.toList() ),
                  aspect.getPreferredNames(), aspect.getName() ) )
            .preferredName( preferredNames )
            .build();
   }

   private List<LangStringDefinitionTypeIec61360> definitions( final List<LangStringDefinitionTypeIec61360> definitions,
         final Set<LangString> preferredNames, final String fallbackName ) {
      if ( !definitions.isEmpty() ) {
         return definitions;
      }

      if ( !preferredNames.isEmpty() ) {
         return preferredNames.stream().map( LangStringMapper.DEFINITION::map ).collect( Collectors.toList() );
      }

      return Collections.singletonList( LangStringMapper.DEFINITION.createLangString( fallbackName, DEFAULT_LOCALE ) );
   }

   private DataTypeIec61360 mapIec61360DataType( final Optional<Characteristic> characteristic ) {
      return mapIec61360DataType(
            characteristic.flatMap( Characteristic::getDataType ).map( Type::getUrn ).orElse( RdfDatatypeUris.LANG_STRING ) );
   }

   private DataTypeIec61360 mapIec61360DataType( final String urn ) {
      final Resource resource = ResourceFactory.createResource( urn );
      return TYPE_MAP.getOrDefault( resource, DataTypeIec61360.STRING );
   }

   /**
    * Measure types require a unit in AAS (AASc-3a-009). Without a unit, the matching count type is
    * used.
    */
   private DataTypeIec61360 mapCharacteristicIec61360DataType( final Optional<Characteristic> characteristic ) {
      final DataTypeIec61360 dataType = mapIec61360DataType( characteristic );
      final boolean hasUnit = characteristic
            .filter( Quantifiable.class::isInstance )
            .map( Quantifiable.class::cast )
            .flatMap( Quantifiable::getUnit )
            .isPresent();
      if ( hasUnit ) {
         return dataType;
      }
      return switch ( dataType ) {
         case REAL_MEASURE -> DataTypeIec61360.REAL_COUNT;
         case INTEGER_MEASURE -> DataTypeIec61360.INTEGER_COUNT;
         default -> dataType;
      };
   }

   private void createSubmodelElement( final SubmodelElementBuilder op, final Context context ) {
      final Property property = context.getProperty();
      final SubmodelElement submodelElement = op.build( property );
      context.setPropertyResult( submodelElement );
      createConceptDescription( property, context );
   }

   @Override
   public Environment visitCharacteristic( final Characteristic characteristic, final Context context ) {
      createSubmodelElement( property -> decideOnMapping( property, context ), context );
      return context.getEnvironment();
   }

   @Override
   public Environment visitCollection( final Collection collection, final Context context ) {
      return visitCollectionProperty( collection, context );
   }

   @Override
   public Environment visitList( final org.eclipse.esmf.metamodel.characteristic.List list, final Context context ) {
      return visitCollectionProperty( list, context );
   }

   @Override
   public Environment visitSet( final org.eclipse.esmf.metamodel.characteristic.Set set, final Context context ) {
      return visitCollectionProperty( set, context );
      // this type is not available in AAS4J
   }

   @Override
   public Environment visitSortedSet( final SortedSet sortedSet, final Context context ) {
      return visitCollectionProperty( sortedSet, context );
   }

   private <T extends Collection> Environment visitCollectionProperty( final T collection, final Context context ) {
      final Optional<Type> dataType = collection.getDataType();
      final DataTypeDefXsd dataTypeDefXsd = dataType
            .filter( Type::isScalar )
            .map( Type::getUrn )
            .map( AasDataTypeMapper::mapAspectTypeToAasXsdDataType )
            .orElse( null );
      final String listIdShort = dataType
            .filter( Entity.class::isInstance )
            .map( DEFAULT_MAPPER::determineIdShortFor )
            .orElse( null );
      final Optional<Reference> semanticIdListElement = dataType
            .filter( Entity.class::isInstance )
            .map( Entity.class::cast )
            .map( entity -> buildReferenceForCollection( DEFAULT_MAPPER.determineIdentifierFor( entity ) ) );

      final SubmodelElementBuilder defaultBuilder = property -> {
         final SubmodelElement value = decideOnMapping( property, context );
         final DefaultSubmodelElementList.Builder submodelBuilder = new DefaultSubmodelElementList.Builder()
               .idShort( AasIdShort.from( listIdShort != null ? listIdShort : property.getName() ) )
               .displayName( LangStringMapper.NAME.map( property.getPreferredNames() ) )
               .description( LangStringMapper.TEXT.map( property.getDescriptions() ) )
               .value( List.of( clearDirectListChildIdShortAndSemanticId( value, dataTypeDefXsd != null ) ) )
               .typeValueListElement( SubmodelToAspectUtils.submodelElementType( value ) )
               .valueTypeListElement( dataTypeDefXsd )
               .supplementalSemanticIds( buildGlobalReferenceForSeeReferences( collection ) )
               .orderRelevant( collection.isOrdered() );

         semanticIdListElement.ifPresent( submodelBuilder::semanticIdListElement );

         if ( !collection.isAnonymous() ) {
            final String propertyUrn = DEFAULT_MAPPER.determineIdentifierFor( property );
            submodelBuilder.semanticId( buildReferenceForCollection( propertyUrn ) );
         }

         return submodelBuilder.build();
      };

      final SubmodelElementBuilder listBuilder =
            tryFindPropertyMapper( context.getProperty() )
                  .flatMap( mapper -> dataType.map(
                        type -> (SubmodelElementBuilder) ( Property property ) -> mapper.mapToAasProperty( type, property, context ) ) )
                  .or( () -> context.getRawPropertyValue()
                        .filter( ArrayNode.class::isInstance )
                        .map( ArrayNode.class::cast )
                        .map( arrayNode -> ( final Property property ) -> {
                           final List<SubmodelElement> values =
                                 clearDirectListChildIdShortsAndSemanticIds( collection, getValues( property, context, arrayNode ) );
                           final String propertyUrn = DEFAULT_MAPPER.determineIdentifierFor( property );
                           return new DefaultSubmodelElementList.Builder()
                                 .idShort( AasIdShort.from( listIdShort != null ? listIdShort : property.getName() ) )
                                 .displayName( LangStringMapper.NAME.map( property.getPreferredNames() ) )
                                 .description( LangStringMapper.TEXT.map( property.getDescriptions() ) )
                                 .value( values )
                                 .typeValueListElement( values.isEmpty()
                                       ? inferEmptyListElementType( property, context )
                                       : SubmodelToAspectUtils.submodelElementType( values.getFirst() ) )
                                 .valueTypeListElement( dataTypeDefXsd )
                                 .orderRelevant( collection.isOrdered() )
                                 .semanticId( buildReferenceForCollection( propertyUrn ) )
                                 .semanticIdListElement( semanticIdListElement.orElse( null ) )
                                 .build();
                        } ) )
                  .orElse( defaultBuilder );

      createSubmodelElement( listBuilder, context );

      return context.getEnvironment();
   }

   private SubmodelElement clearDirectListChildIdShortAndSemanticId( final SubmodelElement submodelElement, final boolean isScalar ) {
      submodelElement.setIdShort( null );
      if ( isScalar ) {
         submodelElement.setSemanticId( null );
      }
      return submodelElement;
   }

   private <T extends Collection> List<SubmodelElement> clearDirectListChildIdShortsAndSemanticIds( final T collection,
         final List<SubmodelElement> submodelElements ) {
      final boolean isScalar = collection.getDataType().map( Type::isScalar ).orElse( false );
      submodelElements.forEach( element -> clearDirectListChildIdShortAndSemanticId( element, isScalar ) );
      return submodelElements;
   }

   // An empty list has no data to derive the child type from, so the type is taken from the mapping of
   // the list's
   // property. A separate context is used so that this mapping does not alter the state of the current
   // visit.
   private AasSubmodelElements inferEmptyListElementType( final Property property, final Context context ) {
      final Context templateContext = new Context( context.getEnvironment(), new DefaultSubmodel.Builder().build() );
      templateContext.setProperty( property );
      return SubmodelToAspectUtils.submodelElementType( decideOnMapping( property, templateContext ) );
   }

   private List<SubmodelElement> getValues( final Property property, final Context context, final ArrayNode arrayNode ) {
      final List<SubmodelElement> values = StreamSupport.stream( arrayNode.spliterator(), false )
            .map( _ -> {
               context.iterate( property );
               return decideOnMapping( property, context );
            } )
            .toList();
      context.finishIteration( property );
      return values;
   }

   // Either will be mapped by adding both the left and the right side to the SubmodelTemplate.
   // No possibilities to mark the SubmodelElements as optional. So both either options are
   // in the result and have to be manually selected.
   // When generating Submodels where data is given however only the present side is added.
   @Override
   public Environment visitEither( final Either either, final Context context ) {
      final List<SubmodelElement> submodelElements = new ArrayList<>();
      final Property property = context.getProperty();
      either.getLeft().getDataType()
            .flatMap( dataType -> handleEitherField( "left", either.getLeft(), property, context ) )
            .ifPresent( submodelElements::add );
      either.getRight().getDataType()
            .flatMap( dataType -> handleEitherField( "right", either.getRight(), property, context ) )
            .ifPresent( submodelElements::add );

      final SubmodelElementList eitherSubModelElements =
            new DefaultSubmodelElementList.Builder()
                  .idShort( AasIdShort.from( either.getName() ) )
                  .typeValueListElement( AasSubmodelElements.DATA_ELEMENT )
                  .displayName( LangStringMapper.NAME.map( either.getPreferredNames() ) )
                  .description( LangStringMapper.TEXT.map( either.getDescriptions() ) )
                  .value( submodelElements )
                  .supplementalSemanticIds( buildGlobalReferenceForSeeReferences( either ) )
                  .build();
      context.setPropertyResult( eitherSubModelElements );
      return context.environment;
   }

   /**
    * Handles one {@code Either} field depending on whether a submodel template or a submodel is
    * generated. In the latter case, a synthetic property is used to access the serialized data and
    * retrieve the value to be added.
    *
    * @param field the name of the {@code Either} field ({@code left} or {@code right})
    * @param fieldCharacteristic the characteristic of the {@code Either} field
    * @param eitherProperty the {@code Either} property itself
    * @param context the current visitor context
    * @return the submodel element for the {@code Either} field
    */
   private Optional<SubmodelElement> handleEitherField( final String field, final Characteristic fieldCharacteristic,
         final Property eitherProperty, final Context context ) {
      Optional<SubmodelElement> result = Optional.empty();
      if ( context.getModelingKind().equals( ModellingKind.INSTANCE ) ) {
         final MetaModelBaseAttributes propertyAttributes = MetaModelBaseAttributes.builder()
               .withUrn( eitherProperty.urn().getUrnPrefix() + eitherProperty.getPayloadName() + field.toUpperCase() )
               .build();
         final Property fieldProperty = new org.eclipse.esmf.metamodel.impl.DefaultProperty( propertyAttributes,
               Optional.of( fieldCharacteristic ), Optional.empty(), true,
               false, Optional.of( field ), false, Optional.empty() );
         context.setProperty( fieldProperty );
         if ( context.getRawPropertyValue().isPresent() ) {
            result = fieldCharacteristic.getDataType().map( dataType -> decideOnMapping( dataType, context.getProperty(), context ) );
         }
         context.getPropertyResult();
      } else {
         result = fieldCharacteristic.getDataType().map( dataType -> decideOnMapping( dataType, context.getProperty(), context ) );
      }

      return result;
   }

   @Override
   public Environment visitQuantifiable( final Quantifiable quantifiable, final Context context ) {
      createSubmodelElement( property -> decideOnMapping( property, context ), context );

      if ( quantifiable.getUnit().isPresent() ) {
         final ConceptDescription conceptDescription =
               context.getConceptDescription( DEFAULT_MAPPER.determineIdentifierFor( context.getProperty() ) );
         final List<EmbeddedDataSpecification> embeddedDataSpecification =
               conceptDescription.getEmbeddedDataSpecifications();
         if ( embeddedDataSpecification.stream().findFirst().isPresent() ) {
            final DataSpecificationIec61360 dataSpecificationContent =
                  (DataSpecificationIec61360) embeddedDataSpecification.stream().findFirst().get().getDataSpecificationContent();
            dataSpecificationContent.setUnit( quantifiable.getUnit().get().getName() );
         }
      }
      return context.environment;
   }

   @Override
   public Environment visitMeasurement( final Measurement measurement, final Context context ) {
      // No special handling required can use Quantifiable mapping implementation
      return visitQuantifiable( measurement, context );
   }

   @Override
   public Environment visitDuration( final Duration duration, final Context context ) {
      // No special handling required can use Quantifiable mapping implementation
      return visitQuantifiable( duration, context );
   }

   @Override
   public Environment visitEnumeration( final Enumeration enumeration, final Context context ) {
      createSubmodelElement( property -> decideOnMapping( property, context ), context );

      final ConceptDescription conceptDescription =
            context.getConceptDescription( DEFAULT_MAPPER.determineIdentifierFor( context.getProperty() ) );
      final List<EmbeddedDataSpecification> embeddedDataSpecification =
            conceptDescription.getEmbeddedDataSpecifications();
      if ( embeddedDataSpecification.stream().findFirst().isPresent() ) {
         final DataSpecificationIec61360 dataSpecificationContent =
               (DataSpecificationIec61360) embeddedDataSpecification.stream().findFirst().get().getDataSpecificationContent();
         dataSpecificationContent.setDataType( mapCharacteristicIec61360DataType( Optional.of( enumeration ) ) );
         final List<ValueReferencePair> valueReferencePairs =
               enumeration.getValues().stream()
                     .map( enumerationValue -> {
                        final String value = enumerationValue.accept( VALUE_SERIALIZER, enumeration );
                        return new DefaultValueReferencePair.Builder()
                              .value( value )
                              .valueId( buildReferenceToEnumValue( enumeration, value ) )
                              .build();
                     } )
                     .collect( Collectors.toList() );

         final ValueList valueList = new DefaultValueList.Builder().valueReferencePairs( valueReferencePairs ).build();
         dataSpecificationContent.setValueList( valueList );
      }

      return context.environment;
   }

   /**
    * Transforms a given enumValue string to a specific format. The transformation is done by removing
    * spaces and special characters from the input string, then appending the first 8 characters of the
    * sha256 hash of the cleaned string to the provided prefix.
    *
    * @param enumValue the input string to be transformed
    * @return the transformed string in the format "_role[8_characters_of_hash]"
    * @throws NoSuchAlgorithmException if the SHA-256 algorithm is not available
    */
   private String transformEnumerationValue( final String enumValue ) throws NoSuchAlgorithmException {
      final String cleanedEnumValue = enumValue.replaceAll( ALLOWS_ENUMERATION_VALUE_REGEX, "" );

      final MessageDigest digest = MessageDigest.getInstance( "SHA-256" );
      final byte[] hashBytes = digest.digest( cleanedEnumValue.getBytes( StandardCharsets.UTF_8 ) );

      final StringBuilder hexString = new StringBuilder();
      for ( final byte b : hashBytes ) {
         hexString.append( String.format( "%02x", b ) );
      }

      final String hashPrefix = hexString.substring( 0, 8 );

      return "_" + cleanedEnumValue + hashPrefix;
   }

   @Override
   public Environment visitState( final State state, final Context context ) {
      // Same handling as with enumerations
      return visitEnumeration( state, context );
   }

   @Override
   public Environment visitSingleEntity( final SingleEntity singleEntity, final Context context ) {
      // Same handling as characteristics
      return visitCharacteristic( singleEntity, context );
   }

   @Override
   public Environment visitStructuredValue( final StructuredValue structuredValue, final Context context ) {
      // https://eclipse-esmf.github.io/samm-specification/snapshot/characteristics.html#structured-value-characteristic
      // AAS cannot handle structuredValues, so we can handle them as ordinary Characteristics
      return visitCharacteristic( structuredValue, context );
   }

   @Override
   public Environment visitCode( final Code code, final Context context ) {
      // is handled similar to a Characteristic. Therefore, no special handling implemented
      return visitCharacteristic( code, context );
   }

   @Override
   public Environment visitTrait( final Trait trait, final Context context ) {
      // AAS submodel templates do not support the specification of constraints for SubmodelElements.
      // Hence, they will be
      // ignored and have to be deduced by resolving a SAMM model referenced by its semanticID
      return visitCharacteristic( trait.getBaseCharacteristic(), context );
   }

   public static class ValueSerializer implements AspectVisitor<String, ModelElement> {
      @Override
      public String visitBase( final ModelElement modelElement, final ModelElement context ) {
         throw new UnsupportedOperationException();
      }

      @Override
      public String visitScalarValue( final ScalarValue value, final ModelElement context ) {
         return context.is( Characteristic.class )
               ? value.getValue().toString()
               : "\"" + value.getValue().toString() + "\"";
      }

      @Override
      public String visitEntityInstance( final EntityInstance instance, final ModelElement context ) {
         return instance.getAssertions().entrySet().stream()
               .map( entry -> String.format( "\"%s\":%s", entry.getKey().getName(), entry.getValue().accept( this, instance ) ) )
               .collect( Collectors.joining( ",", "{", "}" ) );
      }

      @Override
      public String visitCollectionValue( final CollectionValue value, final ModelElement context ) {
         return value.getValues().stream().map( collectionValue -> collectionValue.accept( this, value ) )
               .collect( Collectors.joining( ",", "[", "]" ) );
      }
   }
}

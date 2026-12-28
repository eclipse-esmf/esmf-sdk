/*
 * Copyright (c) 2025 Robert Bosch Manufacturing Solutions GmbH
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

package org.eclipse.esmf.aspectmodel.loader;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.esmf.aspectmodel.AspectLoadingException;
import org.eclipse.esmf.aspectmodel.AspectModelFile;
import org.eclipse.esmf.aspectmodel.Location;
import org.eclipse.esmf.aspectmodel.RdfUtil;
import org.eclipse.esmf.aspectmodel.Violation;
import org.eclipse.esmf.aspectmodel.ViolationReport;
import org.eclipse.esmf.aspectmodel.resolver.AspectModelFileLoader;
import org.eclipse.esmf.aspectmodel.resolver.EitherStrategy;
import org.eclipse.esmf.aspectmodel.resolver.FileSystemStrategy;
import org.eclipse.esmf.aspectmodel.resolver.ModelResolutionViolation;
import org.eclipse.esmf.aspectmodel.resolver.ModelSource;
import org.eclipse.esmf.aspectmodel.resolver.NamespacePackage;
import org.eclipse.esmf.aspectmodel.resolver.ResolutionStrategy;
import org.eclipse.esmf.aspectmodel.resolver.ResolutionStrategySupport;
import org.eclipse.esmf.aspectmodel.resolver.UnresolvedReferenceViolation;
import org.eclipse.esmf.aspectmodel.resolver.exceptions.ModelResolutionException;
import org.eclipse.esmf.aspectmodel.resolver.fs.FlatModelsRoot;
import org.eclipse.esmf.aspectmodel.resolver.modelfile.DefaultAspectModelFile;
import org.eclipse.esmf.aspectmodel.resolver.modelfile.MetaModelFile;
import org.eclipse.esmf.aspectmodel.resolver.modelfile.RawAspectModelFile;
import org.eclipse.esmf.aspectmodel.resolver.parser.SmartToken;
import org.eclipse.esmf.aspectmodel.resolver.parser.TokenRegistry;
import org.eclipse.esmf.aspectmodel.resolver.services.TurtleLoader;
import org.eclipse.esmf.aspectmodel.urn.AspectModelUrn;
import org.eclipse.esmf.aspectmodel.urn.ElementType;
import org.eclipse.esmf.aspectmodel.urn.UrnSyntaxException;
import org.eclipse.esmf.aspectmodel.validation.Validator;
import org.eclipse.esmf.aspectmodel.versionupdate.MetaModelVersionMigrator;
import org.eclipse.esmf.metamodel.Aspect;
import org.eclipse.esmf.metamodel.AspectModel;
import org.eclipse.esmf.metamodel.ModelElement;
import org.eclipse.esmf.metamodel.Namespace;
import org.eclipse.esmf.metamodel.impl.DefaultAspectModel;
import org.eclipse.esmf.metamodel.impl.DefaultNamespace;
import org.eclipse.esmf.metamodel.vocabulary.SammNs;

import com.google.common.collect.Streams;
import io.vavr.control.Either;
import io.vavr.control.Try;
import org.apache.jena.graph.Node;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.ResIterator;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.rdf.model.StmtIterator;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.XSD;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The core class to load an {@link AspectModel}. The AspectModelLoader is also a
 * {@link ModelSource} and allows to list the contents of its configured
 * {@link ResolutionStrategy}s.
 */
public class AspectModelLoader implements ModelSource, ResolutionStrategySupport {
   private static final Logger LOG = LoggerFactory.getLogger( AspectModelLoader.class );

   public static final Supplier<ResolutionStrategy> DEFAULT_STRATEGY = () -> {
      final Path currentDirectory = Path.of( System.getProperty( "user.dir" ) );
      return new FileSystemStrategy( new FlatModelsRoot( currentDirectory ) );
   };

   private final ResolutionStrategy resolutionStrategy;
   private Consumer<Model> mergedModelValidator = model -> {};

   /**
    * Default constructor. When encountering model elements not defined in the current file, this will
    * use the default strategy of looking for definitions of model elements in .ttl files in the
    * current working directory.
    */
   public AspectModelLoader() {
      this( List.of() );
   }

   /**
    * Constructor that takes a single {@link ResolutionStrategy} to control where the loading process
    * should look for definitions of model elements not defined in the current file.
    *
    * @param resolutionStrategy the strategy
    */
   public AspectModelLoader( final ResolutionStrategy resolutionStrategy ) {
      this( List.of( resolutionStrategy ) );
   }

   /**
    * Constructor that takes multiple {@link ResolutionStrategy}s to control where the loading process
    * should look for definitions of model elements not defined in the current file. The strategies are
    * tried one after another until an element definition is found.
    *
    * @param resolutionStrategies the strategies
    */
   public AspectModelLoader( final List<ResolutionStrategy> resolutionStrategies ) {
      TurtleLoader.init();
      if ( 1 == resolutionStrategies.size() ) {
         resolutionStrategy = resolutionStrategies.getFirst();
      } else if ( resolutionStrategies.isEmpty() ) {
         resolutionStrategy = DEFAULT_STRATEGY.get();
      } else {
         resolutionStrategy = new EitherStrategy( resolutionStrategies );
      }
   }

   /**
    * An interface to the AspectModelValidator that validates RDF graphs of the single files before
    * instantiating {@link ModelElement}s
    */
   public class AspectModelLoaderWithValidation {
      private final Validator validator;

      private AspectModelLoaderWithValidation( final Validator validator ) {
         this.validator = validator;
      }

      /**
       * Set up the per-file validator, then delegate a loading call to a real implementation.
       *
       * @param loader the real loading function
       * @param argument the argument for the delegation function
       * @param <T> the type of the delegation function argument
       * @return the validation report on failure ({@link Try.Failure}) or the Aspect Model on success
       *         ({@link Try.Success})
       */
      private <T> Either<ViolationReport, AspectModel> callInternalLoader( final Function<T, AspectModel> loader, final T argument ) {
         mergedModelValidator = model -> {
            final ViolationReport result = validator.validateModel( model );
            if ( result.violations().stream().anyMatch( violation -> violation.severity() == Violation.Severity.ERROR ) ) {
               throw validator.cancelValidation( result );
            }
         };
         return validator.loadModel( () -> loader.apply( argument ) );
      }

      /**
       * Set up the per-file validator, then delegate a loading call to a real implementation.
       *
       * @param loader the real loading function
       * @param argument1 the first argument for the delegation function
       * @param argument2 the second argument for the delegation function
       * @param <T> the type of the first delegation function argument
       * @param <U> the type of the second delegation function argument
       * @return the validation report on failure ({@link Try.Failure}) or the Aspect Model on success
       *         ({@link Try.Success})
       */
      private <T, U> Either<ViolationReport, AspectModel> callInternalLoader( final BiFunction<T, U, AspectModel> loader, final T argument1,
            final U argument2 ) {
         mergedModelValidator = identifiedModel -> {
            final ViolationReport result = validator.validateModel( identifiedModel );
            if ( result.violations().stream().anyMatch( violation -> violation.severity() == Violation.Severity.ERROR ) ) {
               throw validator.cancelValidation( result );
            }
         };
         return validator.loadModel( () -> loader.apply( argument1, argument2 ) );
      }

      /**
       * Sets up validation, then delegates to {@link AspectModelLoader#load(File)}
       */
      public Either<ViolationReport, AspectModel> load( final File file ) {
         return callInternalLoader( AspectModelLoader.this::load, file );
      }

      /**
       * Sets up validation, then delegates to {@link AspectModelLoader#load(Collection)}
       */
      public Either<ViolationReport, AspectModel> load( final Collection<File> files ) {
         return callInternalLoader( AspectModelLoader.this::load, files );
      }

      /**
       * Sets up validation, then delegates to {@link AspectModelLoader#load(AspectModelUrn)}
       */
      public Either<ViolationReport, AspectModel> load( final AspectModelUrn aspectModelUrn ) {
         return callInternalLoader( AspectModelLoader.this::load, aspectModelUrn );
      }

      /**
       * Sets up validation, then delegates to {@link AspectModelLoader#loadNamespace(AspectModelUrn)}
       */
      public Either<ViolationReport, AspectModel> loadNamespace( final AspectModelUrn namespaceUrn ) {
         return callInternalLoader( AspectModelLoader.this::loadNamespace, namespaceUrn );
      }

      /**
       * Sets up validation, then delegates to {@link AspectModelLoader#loadUrns(Collection)}
       */
      public Either<ViolationReport, AspectModel> loadUrns( final Collection<AspectModelUrn> urns ) {
         return callInternalLoader( AspectModelLoader.this::loadUrns, urns );
      }

      /**
       * Sets up validation, then delegates to {@link AspectModelLoader#load(InputStream, URI)}
       */
      public Either<ViolationReport, AspectModel> load( final InputStream inputStream, final URI sourceLocation ) {
         return callInternalLoader( AspectModelLoader.this::load, inputStream, sourceLocation );
      }

      /**
       * Sets up validation, then delegates to {@link AspectModelLoader#loadNamespacePackage(File)}
       */
      public Either<ViolationReport, AspectModel> loadNamespacePackage( final File namespacePackage ) {
         return callInternalLoader( AspectModelLoader.this::loadNamespacePackage, namespacePackage );
      }

      /**
       * Sets up validation, then delegates to {@link AspectModelLoader#loadNamespacePackage(byte[], URI)}
       */
      public Either<ViolationReport, AspectModel> loadNamespacePackage( final byte[] binaryContent, final URI location ) {
         return callInternalLoader( AspectModelLoader.this::loadNamespacePackage, binaryContent, location );
      }

      /**
       * Sets up validation, then delegates to
       * {@link AspectModelLoader#loadNamespacePackage(InputStream, URI)}
       */
      public Either<ViolationReport, AspectModel> loadNamespacePackage( final InputStream inputStream, final URI location ) {
         return callInternalLoader( AspectModelLoader.this::loadNamespacePackage, inputStream, location );
      }

      /**
       * Sets up validation, then delegates to {@link AspectModelLoader#loadAspectModelFiles(Collection)}
       */
      public Either<ViolationReport, AspectModel> loadAspectModelFiles( final Collection<AspectModelFile> inputFiles ) {
         return callInternalLoader( AspectModelLoader.this::loadAspectModelFiles, inputFiles );
      }
   }

   /**
    * Returns a view to the AspectModelLoader that will not only perform loading operations but also
    * validate loaded files
    *
    * @param validator the validator to use
    * @return the view to this AspectModelLoader
    */
   public AspectModelLoaderWithValidation withValidation( final Validator validator ) {
      return new AspectModelLoaderWithValidation( validator );
   }

   /**
    * Load an Aspect Model from a given file
    *
    * @param file the file
    * @return the Aspect Model
    */
   public AspectModel load( final File file ) {
      return load( List.of( file ) );
   }

   /**
    * Load a set of files into a single Aspect Model
    *
    * @param files the files
    * @return the Aspect Model
    */
   public AspectModel load( final Collection<File> files ) {
      final List<AspectModelFile> migratedFiles = files.stream()
            .map( AspectModelFileLoader::load )
            .map( this::migrate )
            .toList();
      final LoaderContext loaderContext = new LoaderContext();
      resolve( migratedFiles, loaderContext );
      return loadAspectModelFiles( loaderContext.loadedFiles() );
   }

   /**
    * Load an Aspect Model from a given AspectModelFile
    *
    * @param file the file
    * @return the Aspect Model
    */
   public AspectModel load( final AspectModelFile file ) {
      return loadAndResolveAspectModelFiles( List.of( file ) );
   }

   /**
    * Load a set of AspectModelFiles into a single Aspect Model
    *
    * @param files the files
    * @return the Aspect Model
    */
   public AspectModel loadAndResolveAspectModelFiles( final Collection<AspectModelFile> files ) {
      final List<AspectModelFile> migratedFiles = files.stream()
            .map( this::migrate )
            .toList();
      final LoaderContext loaderContext = new LoaderContext();
      resolve( migratedFiles, loaderContext );
      return loadAspectModelFiles( loaderContext.loadedFiles() );
   }

   /**
    * Load an Aspect Model by transitively resolving a given input URN
    *
    * @param urn the Aspect Model URN
    * @return the Aspect Model
    */
   public AspectModel load( final AspectModelUrn urn ) {
      return loadUrns( List.of( urn ) );
   }

   /**
    * Loads all contents of a complete namespace into an Aspect Model
    *
    * @param urn the namespace URN
    * @return the Aspect Model
    */
   public AspectModel loadNamespace( final AspectModelUrn urn ) {
      if ( !urn.getName().isEmpty() ) {
         throw new AspectLoadingException( "URN " + urn + " does not denote a namespace" );
      }
      return loadAspectModelFiles( loadContentsForNamespace( urn ).toList() );
   }

   /**
    * Load an Aspect Model by transitively resolving a set of given input URNs
    *
    * @param urns the Aspect Model URNs
    * @return the Aspect Model
    */
   public AspectModel loadUrns( final Collection<AspectModelUrn> urns ) {
      final LoaderContext loaderContext = new LoaderContext();
      for ( final AspectModelUrn inputUrn : urns ) {
         loaderContext.enqueue( inputUrn.toString() );
      }
      resolve( List.of(), loaderContext );
      return loadAspectModelFiles( loaderContext.loadedFiles() );
   }

   /**
    * Load an Aspect Model from a String containing the RDF/Turtle represenatation and set the srouce
    * location
    * for this input
    *
    * @param turtleRepresentation the document as RDF/Turtle
    * @param sourceLocation the source location for the model
    * @return the Aspect Model
    */
   public AspectModel load( final String turtleRepresentation, final URI sourceLocation ) {
      final AspectModelFile rawFile = AspectModelFileLoader.load( turtleRepresentation, sourceLocation );
      final AspectModelFile migratedModel = migrate( rawFile );
      final LoaderContext loaderContext = new LoaderContext();
      resolve( List.of( migratedModel ), loaderContext );
      return loadAspectModelFiles( loaderContext.loadedFiles() );
   }

   /**
    * Load an Aspect Model (.ttl) from an input stream and set the source location for this input. For
    * loading an Aspect Model Namespace Package (.zip), use
    * {@link #loadNamespacePackage(InputStream, URI)} instead.
    *
    * @param inputStream the input stream
    * @param sourceLocation the source location for the model
    * @return the Aspect Model
    */
   public AspectModel load( final InputStream inputStream, final URI sourceLocation ) {
      final AspectModelFile rawFile = AspectModelFileLoader.load( inputStream, sourceLocation );
      final AspectModelFile migratedModel = migrate( rawFile );
      final LoaderContext loaderContext = new LoaderContext();
      resolve( List.of( migratedModel ), loaderContext );
      return loadAspectModelFiles( loaderContext.loadedFiles() );
   }

   /**
    * Load a Namespace Package (Archive) from a File
    *
    * @param namespacePackage the archive file
    * @return the Aspect Model
    */
   public AspectModel loadNamespacePackage( final File namespacePackage ) {
      if ( !namespacePackage.exists() || !namespacePackage.isFile() ) {
         throw new AspectLoadingException( "The specified file does not exist or is not a file." );
      }

      try ( final InputStream inputStream = new FileInputStream( namespacePackage ) ) {
         return loadNamespacePackage( inputStream, namespacePackage.toURI() );
      } catch ( final IOException exception ) {
         LOG.error( "Error reading the file: {}", namespacePackage.getAbsolutePath(), exception );
         throw new AspectLoadingException( "Error reading the file: " + namespacePackage.getAbsolutePath(), exception );
      }
   }

   /**
    * Load a namespace package from binary with a given location. The location is not resolved or
    * loaded from, but is only attached to the files loaded from the input stream to indicate their
    * original source, e.g., file system location or URL.
    *
    * @param location the source location
    * @param binaryContent the ZIP content
    * @return the loaded and resolved Aspect Model
    */
   public AspectModel loadNamespacePackage( final byte[] binaryContent, final URI location ) {
      final List<AspectModelFile> packageFiles = new NamespacePackage( binaryContent, location ).loadContents().toList();
      final LoaderContext loaderContext = new LoaderContext();
      resolve( packageFiles, loaderContext );
      return loadAspectModelFiles( loaderContext.loadedFiles() );
   }

   /**
    * Load a namespace package from an input stream with a given location. The location is not resolved
    * or loaded from, but is only attached to the files loaded from the input stream to indicate their
    * original source, i.e., a file system location or URL of the namespace package. For example, if
    * the namespace package is located at {@code file:/some/path/package.zip} or
    * {@code https://example.com/package.zip}, the files in the package will have a location URI such
    * as {@code jar:file:/some/path/package.zip!/com.example.namespace/1.0.0/AspectModel.ttl} or
    * {@code jar:https://example.com/package.zip!/com.example.namespace/1.0.0/AspectModel.ttl},
    * respectively, as described in the JavaDoc for {@link JarURLConnection}.
    *
    * @param location the source location
    * @param inputStream the input stream to load the ZIP content from
    * @return the loaded and resolved Aspect Model
    */
   public AspectModel loadNamespacePackage( final InputStream inputStream, final URI location ) {
      final List<AspectModelFile> packageFiles = new NamespacePackage( inputStream, location ).loadContents().toList();
      final LoaderContext loaderContext = new LoaderContext();
      resolve( packageFiles, loaderContext );
      return loadAspectModelFiles( loaderContext.loadedFiles() );
   }

   private AspectModelFile migrate( final AspectModelFile file ) {
      return MetaModelVersionMigrator.INSTANCE.apply( file );
   }

   private record LoaderContext(
         Set<String> resolvedUrns,
         Set<AspectModelFile> loadedFiles,
         Set<URI> loadedSourceLocations,
         Deque<String> unresolvedUrns,
         Set<String> pendingUrns,
         Deque<AspectModelFile> unresolvedFiles
   ) {
      private LoaderContext() {
         this( new HashSet<>(), new LinkedHashSet<>(), new HashSet<>(), new ArrayDeque<>(), new HashSet<>(), new ArrayDeque<>() );
      }

      private void enqueue( final String urn ) {
         if ( !resolvedUrns.contains( urn ) && pendingUrns.add( urn ) ) {
            unresolvedUrns.add( urn );
         }
      }
   }

   /**
    * Adapter that enables the resolver to handle URNs with the legacy "urn:bamm:" prefix.
    *
    * @param urn the URN to clean up
    * @return the original URN (if using valid urn:samm: scheme) or the cleaned up URN
    */
   private String replaceLegacyBammUrn( final String urn ) {
      if ( urn.startsWith( "urn:bamm:" ) ) {
         return urn.replace( "urn:bamm:", AspectModelUrn.PROTOCOL_AND_NAMESPACE_PREFIX );
      }
      return urn;
   }

   private boolean containsType( final Model model, final String urn ) {
      if ( model.contains( model.createResource( urn ), RDF.type, (RDFNode) null ) ) {
         return true;
      }
      if ( urn.startsWith( AspectModelUrn.PROTOCOL_AND_NAMESPACE_PREFIX ) ) {
         // when deriving a URN from file (via "fileToUrn" method - mainly in samm-cli scenarios),
         // we assume new "samm" format, but could actually have been the old "bamm"
         return model.contains( model.createResource( toLegacyBammUrn( urn ) ), RDF.type, (RDFNode) null );
      }
      return false;
   }

   private String toLegacyBammUrn( final String urn ) {
      if ( urn.startsWith( AspectModelUrn.PROTOCOL_AND_NAMESPACE_PREFIX ) ) {
         return urn.replace( AspectModelUrn.PROTOCOL_AND_NAMESPACE_PREFIX, "urn:bamm:" );
      }
      return urn;
   }

   private Optional<AspectModelFile> applyResolutionStrategy( final String urn ) {
      if ( urn.startsWith( RDF.getURI() ) || urn.startsWith( XSD.getURI() ) ) {
         return Optional.empty();
      }

      try {
         final AspectModelUrn aspectModelUrn = AspectModelUrn.fromUrn( replaceLegacyBammUrn( urn ) );
         if ( ElementType.NONE != aspectModelUrn.getElementType() ) {
            return Optional.empty();
         }
         final AspectModelFile resolutionResult = resolutionStrategy.apply( aspectModelUrn, this );
         if ( !containsType( resolutionResult.sourceModel(), urn ) ) {
            throw new AspectLoadingException(
                  "Resolution strategy returned a model which does not contain element definition for " + urn );
         }
         return Optional.of( resolutionResult );
      } catch ( final UrnSyntaxException exception ) {
         // This happens if the URN to load is no actual URN.
         // If it's no valid Aspect Model URN but some other URI (e.g., a samm:see value), there is nothing
         // to resolve, so we return just an empty model.
         return Optional.empty();
      }
   }

   private void urnsFromModelNeedResolution( final AspectModelFile modelFile, final LoaderContext context ) {
      Streams.stream( modelFile.sourceModel().listStatements( null, RDF.type, (RDFNode) null ) )
            .map( Statement::getSubject )
            .filter( Resource::isURIResource )
            .map( Resource::getURI )
            .filter( uri -> uri.startsWith( AspectModelUrn.PROTOCOL_AND_NAMESPACE_PREFIX ) )
            .forEach( urn -> context.resolvedUrns().add( urn ) );

      RdfUtil.getAllUrnsInModelExceptOnlyReferencedBySee( modelFile.sourceModel() ).stream()
            .map( AspectModelUrn::toString )
            .filter( urn -> !context.resolvedUrns().contains( urn ) )
            .filter( urn -> SammNs.wellKnownNamespaces().noneMatch( rdfNamespace -> urn.startsWith( rdfNamespace.getNamespace() ) ) )
            .forEach( context::enqueue );
   }

   private void markModelFileAsLoaded( final AspectModelFile modelFile, final LoaderContext context ) {
      if ( context.loadedFiles().contains( modelFile ) || context.loadedSourceLocations().contains( modelFile.sourceUri() ) ) {
         return;
      }

      context.loadedFiles().add( modelFile );
      context.loadedSourceLocations().add( modelFile.sourceUri() );
      urnsFromModelNeedResolution( modelFile, context );
   }

   private void resolve( final List<AspectModelFile> inputFiles, final LoaderContext context ) {
      for ( final AspectModelFile aspectModelFile : inputFiles ) {
         context.unresolvedFiles().push( aspectModelFile );
      }

      final List<ModelResolutionViolation> loadingFailures = new ArrayList<>();
      while ( !context.unresolvedFiles().isEmpty() ) {
         final AspectModelFile modelFile = context.unresolvedFiles().pop();
         if ( context.loadedFiles().contains( modelFile ) ) {
            continue;
         }
         markModelFileAsLoaded( modelFile, context );
      }

      while ( !context.unresolvedUrns().isEmpty() ) {
         final String urn = context.unresolvedUrns().pop();
         context.pendingUrns().remove( urn );
         if ( context.resolvedUrns().contains( urn ) ) {
            continue;
         }
         try {
            applyResolutionStrategy( urn )
                  .map( this::migrate )
                  .ifPresent( resolvedFile -> markModelFileAsLoaded( resolvedFile, context ) );
         } catch ( final ModelResolutionException exception ) {
            // If one element can not be resolved, collect its cause and continue, so that
            // we can create a comprehensive overview of all elements that can not be resolved
            if ( exception.getCheckedLocations().isEmpty() ) {
               throw exception;
            } else {
               loadingFailures.addAll( exception.getCheckedLocations() );
            }
         }
      }

      if ( !loadingFailures.isEmpty() ) {
         throw new ModelResolutionException( translateLoadingFailures( loadingFailures, context.loadedFiles() ) );
      }
   }

   private List<Violation> translateLoadingFailures( final List<ModelResolutionViolation> loadingFailures,
         final Set<AspectModelFile> files ) {
      final List<Violation> result = new ArrayList<>();
      final Map<AspectModelUrn, List<ModelResolutionViolation>> loadingFailuresByUrn = new HashMap<>();
      for ( final ModelResolutionViolation loadingFailure : loadingFailures ) {
         // keep original violation if it does not contain a potentially locatable urn
         if ( loadingFailure.element().isEmpty() ) {
            result.add( loadingFailure );
            continue;
         }
         loadingFailuresByUrn.computeIfAbsent( loadingFailure.element().get(), _ -> new ArrayList<>() ).add( loadingFailure );
      }

      for ( final Map.Entry<AspectModelUrn, List<ModelResolutionViolation>> entry : loadingFailuresByUrn.entrySet() ) {
         final AspectModelUrn failureUrn = entry.getKey();
         final List<ModelResolutionViolation> urnLoadingFailures = entry.getValue();
         final List<UnresolvedReferenceViolation> locatedUrnLoadingFailures =
               locateFailureReferencesInFile( failureUrn, urnLoadingFailures, files );
         // keep original violations if no reference location could be found
         if ( locatedUrnLoadingFailures.isEmpty() ) {
            result.addAll( urnLoadingFailures );
         } else {
            result.addAll( locatedUrnLoadingFailures );
         }
      }
      return result;
   }

   private List<UnresolvedReferenceViolation> locateFailureReferencesInFile(
         final AspectModelUrn urn, final List<ModelResolutionViolation> urnLoadingFailures, final Set<AspectModelFile> files ) {
      final List<UnresolvedReferenceViolation> references = new ArrayList<>();
      for ( final AspectModelFile file : files ) {
         referenceTokens( urn, file ).forEach( token -> {
            final AspectModelFile source = token.getOriginatingFile() == null ? file : token.getOriginatingFile();
            references.add( new UnresolvedReferenceViolation( urn, file.sourceUri(), source::sourceRepresentation, token.location(),
                  urnLoadingFailures ) );
         } );
      }
      return references;
   }

   private Stream<SmartToken> referenceTokens( final AspectModelUrn urn, final AspectModelFile file ) {
      final Set<Location> locations = new HashSet<>();
      return file.sourceModel().getGraph().stream()
            .flatMap( triple -> Stream.of( triple.getSubject(), triple.getPredicate(), triple.getObject() ) )
            .filter( node -> node.isURI() && replaceLegacyBammUrn( node.getURI() ).equals( urn.toString() ) )
            .flatMap( node -> TokenRegistry.getToken( node ).stream() )
            .filter( token -> file.sourceUri().equals( token.getSourceDocument() ) )
            .filter( token -> locations.add( token.location() ) );
   }

   /**
    * Checks if a given model contains the definition of a model element.
    *
    * @param aspectModelFile the model file
    * @param urn the URN of the model element
    * @return true if the model contains the definition of the model element
    */
   @Override
   public boolean containsDefinition( final AspectModelFile aspectModelFile, final AspectModelUrn urn ) {
      final Model model = aspectModelFile.sourceModel();
      boolean result = model.contains( model.createResource( urn.toString() ), RDF.type, (RDFNode) null );
      if ( result ) {
         LOG.trace( "Checking if model contains {}: {}", urn, result );
         return result;
      }
      if ( model.getNsPrefixMap().values().stream().anyMatch( prefixUri -> prefixUri.startsWith( "urn:bamm:" ) ) ) {
         result = model.contains(
               model.createResource( urn.toString().replace( AspectModelUrn.PROTOCOL_AND_NAMESPACE_PREFIX, "urn:bamm:" ) ), RDF.type,
               (RDFNode) null );
         LOG.trace( "Checking if model contains {}: {}", urn, result );
         return result;
      }
      LOG.trace( "Checking if model contains {}: {}", urn, result );
      return result;
   }

   /**
    * Creates a new empty Aspect Model.
    *
    * @return A new empty Aspect Model
    */
   public AspectModel emptyModel() {
      return new DefaultAspectModel( new ArrayList<>(), ModelFactory.createDefaultModel(), new ArrayList<>() );
   }

   private Model buildMergedModel( final Collection<AspectModelFile> files ) {
      final Map<String, AspectModelFile> definedElements = new HashMap<>();
      final Map<URI, Model> graphContent = new HashMap<>();
      graphContent.put( URI.create( SammNs.SAMM.getUri() ), MetaModelFile.metaModelDefinitions() );
      for ( final AspectModelFile file : files ) {
         for ( final StmtIterator iterator = file.sourceModel().listStatements( null, RDF.type, (RDFNode) null ); iterator.hasNext(); ) {
            final Resource subject = iterator.next().getSubject();
            Optional.ofNullable( subject.getURI() )
                  .flatMap( uri -> Optional.ofNullable( definedElements.get( uri ) ) )
                  .ifPresent( fileWithPreviousDefinition -> {
                     throw new AspectLoadingException( file == fileWithPreviousDefinition
                           ? "Duplicate definition of %s in file %s".formatted( subject.getURI(), file.humanReadableLocation() )
                           : "Duplicate definition of %s in both %s and %s".formatted( subject.getURI(), file.humanReadableLocation(),
                                 fileWithPreviousDefinition.humanReadableLocation() ) );
                  } );
            definedElements.put( subject.getURI(), file );
         }

         final URI graphName = file.sourceUri();
         if ( graphName == null ) {
            throw new AspectLoadingException( "AspectModelFile has no source URI, cannot merge models." );
         }
         graphContent.put( graphName, file.sourceModel() );
      }
      return RdfUtil.mergedView( graphContent );
   }

   /**
    * Creates a new Aspect Model from a collection of {@link AspectModelFile}s. The AspectModelFiles
    * can be {@link RawAspectModelFile} (i.e., not contain {@link ModelElement} instances yet); this
    * method takes care of instantiating the model elements. Note that this method does not resolve
    * elements from the input files. In order to load a collection of AspectModelFiles including
    * model resolution, use {@link #loadAndResolveAspectModelFiles(Collection)}.
    *
    * @param inputFiles the list of input files
    * @return the Aspect Model
    */
   public AspectModel loadAspectModelFiles( final Collection<AspectModelFile> inputFiles ) {
      final Collection<AspectModelFile> migratedInputs = inputFiles.stream()
            .map( this::migrate )
            .toList();

      final Model mergedModel = buildMergedModel( migratedInputs );
      mergedModelValidator.accept( mergedModel );

      final List<ModelElement> elements = new ArrayList<>();
      final List<AspectModelFile> files = new ArrayList<>();
      for ( final AspectModelFile file : migratedInputs ) {
         final DefaultAspectModelFile aspectModelFile = new DefaultAspectModelFile( file.sourceModel(), file.headerComment(),
               file.sourceUri() );
         files.add( aspectModelFile );
      }

      final ModelElementFactory modelElementFactory = new ModelElementFactory( mergedModel, Map.of(), createSourceLocator( files ) );
      for ( final AspectModelFile file : files ) {
         final Model model = file.sourceModel();
         final StmtIterator statements = model.listStatements( null, RDF.type, (RDFNode) null );
         final List<ModelElement> fileElements;
         try {
            fileElements = Streams.stream( statements )
                  .filter(
                        statement -> !statement.getObject().isURIResource() || !statement.getResource().equals( SammNs.SAMM.Namespace() ) )
                  .map( Statement::getSubject )
                  .filter( RDFNode::isURIResource )
                  // use 'wrapAsResource' here to keep the same node instead of creating a new one with
                  // createResource()
                  .map( resource -> mergedModel.wrapAsResource( resource.asNode() ) )
                  .map( resource -> modelElementFactory.create( ModelElement.class, resource ) )
                  .toList();
         } finally {
            statements.close();
         }
         ( (DefaultAspectModelFile) file ).setElements( fileElements );
         elements.addAll( fileElements );
      }

      setNamespaces( files, elements );
      elements.stream()
            .filter( modelElement -> modelElement.is( Aspect.class ) )
            .findFirst()
            .ifPresent( aspect -> mergedModel.setNsPrefix( "", aspect.urn().getUrnPrefix() ) );
      for ( final AspectModelFile file : files ) {
         if ( 1 < file.aspects().size() ) {
            throw new AspectLoadingException(
                  "Aspect Model file " + file.humanReadableLocation() + " contains " + file.aspects().size()
                        + " aspects, but may only contain one." );
         }
      }
      return new DefaultAspectModel( files, mergedModel, elements );
   }

   private Function<RDFNode, AspectModelFile> createSourceLocator( final Collection<AspectModelFile> files ) {
      final Map<Node, AspectModelFile> sourceFiles = new HashMap<>();
      final Map<URI, AspectModelFile> filesByUri = new HashMap<>();
      for ( final AspectModelFile file : files ) {
         filesByUri.put( file.sourceUri(), file );
         final ResIterator subjects = file.sourceModel().listSubjects();
         try {
            subjects.forEachRemaining( subject -> {
               if ( subject.hasProperty( RDF.type ) ) {
                  sourceFiles.put( subject.asNode(), file );
               } else {
                  sourceFiles.putIfAbsent( subject.asNode(), file );
               }
            } );
         } finally {
            subjects.close();
         }
      }
      return node -> {
         final AspectModelFile definitionFile = sourceFiles.get( node.asNode() );
         if ( definitionFile != null ) {
            return definitionFile;
         }
         return TokenRegistry.getToken( node.asNode() )
               .map( token -> filesByUri.get( token.getSourceDocument() ) )
               .orElseGet( () -> files.stream()
                     .filter( file -> file.sourceModel().contains( null, null, node ) )
                     .findFirst().orElseThrow( () -> new AspectLoadingException( "No source file found for " + node ) ) );
      };
   }

   /**
    * Sets up the namespace references in the collection of newly created AspectModelFiles
    *
    * @param files the files
    * @param elements the collection of all model elements across all files
    */
   private void setNamespaces( final Collection<AspectModelFile> files, final Collection<ModelElement> elements ) {
      final Map<String, List<ModelElement>> elementsGroupedByNamespaceUrn = elements.stream()
            .filter( element -> !element.isAnonymous() )
            .collect( Collectors.groupingBy( element -> element.urn().getNamespaceIdentifier() ) );
      for ( final AspectModelFile file : files ) {
         final Optional<String> optionalNamespaceUrn =
               Optional.ofNullable( file.sourceModel().getNsPrefixURI( "" ) )
                     .map( urnPrefix -> urnPrefix.split( "#" )[0] )
                     .or( () -> file.elements().stream()
                           .filter( element -> !element.isAnonymous() )
                           .map( element -> element.urn().getNamespaceIdentifier() )
                           .findAny() );
         if ( optionalNamespaceUrn.isEmpty() ) {
            continue;
         }

         final String namespaceUrn = optionalNamespaceUrn.get();
         MetaModelBaseAttributes namespaceDefinition = null;
         AspectModelFile fileContainingNamespaceDefinition = null;
         final List<ModelElement> elementsForUrn = elementsGroupedByNamespaceUrn.get( namespaceUrn );
         if ( null != elementsForUrn ) {
            for ( final ModelElement element : elementsForUrn ) {
               final AspectModelFile elementFile = element.getSourceFile();
               if ( elementFile.sourceModel().contains( null, RDF.type, SammNs.SAMM.Namespace() ) ) {
                  final Model model = elementFile.sourceModel();
                  final ModelElementFactory modelElementFactory = new ModelElementFactory( model, Map.of(), r -> null );
                  final Resource namespaceResource = model.listStatements( null, RDF.type, SammNs.SAMM.Namespace() )
                        .mapWith( Statement::getSubject )
                        .toList().getFirst();
                  namespaceDefinition = modelElementFactory.createBaseAttributes( namespaceResource );
                  fileContainingNamespaceDefinition = elementFile;
                  break;
               }
            }
         }

         final Namespace namespace = new DefaultNamespace( namespaceUrn, elementsGroupedByNamespaceUrn.get( namespaceUrn ),
               Optional.ofNullable( fileContainingNamespaceDefinition ), Optional.ofNullable( namespaceDefinition ) );
         ( (DefaultAspectModelFile) file ).setNamespace( namespace );
      }
   }

   /**
    * Creates a new Aspect Model that contains the closure of two input Aspect Models
    *
    * @param aspectModel1 the first input Aspect Model
    * @param aspectModel2 the second input Aspect Model
    * @return the merged Aspect Model
    */
   public AspectModel merge( final AspectModel aspectModel1, final AspectModel aspectModel2 ) {
      final List<AspectModelFile> files = new ArrayList<>( aspectModel1.files() );
      final Set<URI> locations = aspectModel1.files().stream()
            .map( AspectModelFile::sourceUri )
            .collect( Collectors.toSet() );
      for ( final AspectModelFile file : aspectModel2.files() ) {
         if ( !locations.contains( file.sourceUri() ) ) {
            files.add( file );
         }
      }
      return loadAspectModelFiles( files );
   }

   /**
    * Lists the URIs of all Aspect Model files for all configured resolution strategies
    *
    * @return the URIs
    */
   @Override
   public Stream<URI> listContents() {
      return resolutionStrategy.listContents();
   }

   /**
    * Lists the URIs of all Aspect Model files for a given namespace for all configured resolution
    * strategies
    *
    * @param namespace the namespace
    * @return the URIs
    */
   @Override
   public Stream<URI> listContentsForNamespace( final AspectModelUrn namespace ) {
      return resolutionStrategy.listContentsForNamespace( namespace );
   }

   /**
    * Returns all loadable Aspect Model files from all configured resolution strategies
    *
    * @return the Aspect Model files
    */
   @Override
   public Stream<AspectModelFile> loadContents() {
      return resolutionStrategy.loadContents();
   }

   /**
    * Returns all loadable Aspect Model files for a given namespace from all configured resolution
    * strategies
    *
    * @param namespace the namespace
    * @return the Aspect Model files
    */
   @Override
   public Stream<AspectModelFile> loadContentsForNamespace( final AspectModelUrn namespace ) {
      return resolutionStrategy.loadContentsForNamespace( namespace );
   }
}

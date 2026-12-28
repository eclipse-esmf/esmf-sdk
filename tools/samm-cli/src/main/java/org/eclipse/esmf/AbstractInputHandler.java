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

package org.eclipse.esmf;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.jena.rdf.model.Model;

import org.eclipse.esmf.aspectmodel.ViolationReport;
import org.eclipse.esmf.aspectmodel.loader.AspectModelLoader;
import org.eclipse.esmf.aspectmodel.resolver.ExternalResolverStrategy;
import org.eclipse.esmf.aspectmodel.resolver.FileSystemStrategy;
import org.eclipse.esmf.aspectmodel.resolver.GithubRepository;
import org.eclipse.esmf.aspectmodel.resolver.ResolutionStrategy;
import org.eclipse.esmf.aspectmodel.resolver.exceptions.ModelResolutionException;
import org.eclipse.esmf.aspectmodel.resolver.fs.StructuredModelsRoot;
import org.eclipse.esmf.aspectmodel.resolver.github.GitHubStrategy;
import org.eclipse.esmf.aspectmodel.resolver.github.GithubModelSourceConfig;
import org.eclipse.esmf.aspectmodel.resolver.github.GithubModelSourceConfigBuilder;
import org.eclipse.esmf.aspectmodel.validation.services.AspectModelValidator;
import org.eclipse.esmf.aspectmodel.validation.services.DetailedViolationFormatter;
import org.eclipse.esmf.aspectmodel.validation.services.ViolationFormatter;
import org.eclipse.esmf.exception.CommandException;
import org.eclipse.esmf.metamodel.Aspect;
import org.eclipse.esmf.metamodel.AspectModel;

import io.vavr.control.Either;

/**
 * Base functionality for all InputHandler implementations
 */
@SuppressWarnings( "UseOfSystemOutOrSystemErr" )
public abstract class AbstractInputHandler implements InputHandler {
   protected final String input;
   protected final ResolverConfigurationMixin resolverConfig;
   protected final boolean details;
   protected final boolean validate;
   protected final ReportKeepingValidator validator;
   protected final ViolationFormatter violationFormatter;

   /**
    * Keeps the report of the validation done while loading, so that findings that do not prevent
    * loading can be printed without validating again
    */
   protected static class ReportKeepingValidator extends AspectModelValidator {
      private ViolationReport report = ViolationReport.EMPTY;

      @Override
      public ViolationReport validateModel( final Model model ) {
         report = super.validateModel( model );
         return report;
      }
   }

   public AbstractInputHandler( final String input, final ResolverConfigurationMixin resolverConfig, final boolean details,
         final boolean validate ) {
      this.input = input;
      this.resolverConfig = resolverConfig;
      this.details = details;
      this.validate = validate;
      validator = new ReportKeepingValidator();

      violationFormatter = details
            ? new DetailedViolationFormatter()
            : new ViolationFormatter( new JansiRdfSyntaxHighlighter(), "Use --details for more information." );
   }

   /**
    * Returns the list of resolution strategies specific to this input type
    *
    * @return the resolution strategies
    */
   protected abstract List<ResolutionStrategy> resolutionStrategies();

   /**
    * Returns the expected Aspect name depending on the input, e.g. the file base name.
    *
    * @return the expected Aspect name
    */
   protected abstract String expectedAspectName();

   protected List<ResolutionStrategy> configuredStrategies() {
      if ( resolverConfig == null ) {
         return List.of();
      }
      return Stream.of(
            Optional.ofNullable( resolverConfig.modelsRoots ).orElse( List.of() )
                  .stream()
                  .map( modelsRoot -> new FileSystemStrategy( new StructuredModelsRoot( Path.of( modelsRoot ) ) ) ),
            Optional.ofNullable( resolverConfig.commandLine )
                  .orElse( List.of() )
                  .stream()
                  .map( ExternalResolverStrategy::new ),
            Optional.ofNullable( resolverConfig.gitHubResolverOptions ).orElse( List.of() )
                  .stream()
                  .map( options -> buildGithubModelSourceConfig( options, resolverConfig.gitHubToken ) )
                  .flatMap( Optional::stream )
                  .map( GitHubStrategy::new ) )
            .<ResolutionStrategy>flatMap( Function.identity() )
            .toList();
   }

   private Optional<GithubModelSourceConfig> buildGithubModelSourceConfig(
         final ResolverConfigurationMixin.GitHubResolverOptions options, final String globalGitHubToken ) {
      if ( options.gitHubName == null ) {
         return Optional.empty();
      }
      final String[] parts = options.gitHubName.split( "/" );
      final String owner = parts[0];
      final String repositoryName = parts[1];
      final GithubRepository.Ref branchOrTag = options.gitHubTag != null
            ? new GithubRepository.Tag( options.gitHubTag )
            : new GithubRepository.Branch( options.gitHubBranch );
      final GithubRepository repository = new GithubRepository( owner, repositoryName, branchOrTag );
      return Optional.of( GithubModelSourceConfigBuilder.builder()
            .repository( repository )
            .directory( options.gitHubDirectory )
            .token( options.token != null ? globalGitHubToken : options.token )
            .build() );
   }

   @Override
   public AspectModelLoader aspectModelLoader() {
      return new AspectModelLoader( resolutionStrategies() );
   }

   @Override
   public ViolationReport validationReport() {
      return validator.report;
   }

   protected AspectModel getAspectModelOrPrintValidationReport( final Either<ViolationReport, AspectModel> validModelOrViolations ) {
      if ( validModelOrViolations.isLeft() ) {
         System.out.println( violationFormatter.apply( validModelOrViolations.getLeft() ) );
         System.exit( 1 );
         return null;
      }
      return validModelOrViolations.get();
   }

   protected AspectModel applyAspectModelLoader( final Function<AspectModelLoader, AspectModel> loader ) {
      final Either<ViolationReport, AspectModel> validModelOrViolations = validator.loadModel( () -> loader.apply( aspectModelLoader() ) );
      return getAspectModelOrPrintValidationReport( validModelOrViolations );
   }

   @Override
   public Aspect loadAspect() {
      final AspectModel aspectModel = loadAspectModel();

      final String expectedAspectName = expectedAspectName();
      if ( aspectModel.aspects().isEmpty() ) {
         throw new CommandException( new ModelResolutionException( "No Aspects were found in the model" ) );
      }
      if ( aspectModel.aspects().size() == 1 ) {
         return aspectModel.aspect();
      }
      return aspectModel.aspects().stream()
            .filter( aspect -> aspect.getName().equals( expectedAspectName ) )
            .findFirst()
            .orElseThrow( () -> new ModelResolutionException(
                  "Found multiple Aspects in the input " + input + ", but none is called '"
                        + expectedAspectName + "': " + aspectModel.aspects().stream().map( Aspect::getName )
                              .collect( Collectors.joining( ", " ) ) ) );
   }
}

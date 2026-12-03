/*
 * Copyright (c) 2026 Robert Bosch Manufacturing Solutions GmbH, Germany. All rights reserved.
 */

package org.eclipse.esmf.turtle.languageserver.aspect.navigation;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.eclipse.esmf.aspectmodel.AspectModelFile;
import org.eclipse.esmf.aspectmodel.resolver.ResolutionStrategy;
import org.eclipse.esmf.aspectmodel.resolver.ResolutionStrategySupport;
import org.eclipse.esmf.aspectmodel.resolver.exceptions.ModelResolutionException;
import org.eclipse.esmf.aspectmodel.resolver.github.GitHubStrategy;
import org.eclipse.esmf.aspectmodel.resolver.github.GithubModelSourceConfig;
import org.eclipse.esmf.aspectmodel.resolver.modelfile.RawAspectModelFileBuilder;
import org.eclipse.esmf.aspectmodel.urn.AspectModelUrn;

public class GithubMaterializingStrategy implements ResolutionStrategy {
   private final GithubModelSourceConfig config;
   private volatile GitHubStrategy delegate;

   public GithubMaterializingStrategy( final GithubModelSourceConfig config ) {
      this.config = config;
      delegate = new GitHubStrategy( config );
   }

   @Override
   public AspectModelFile apply( final AspectModelUrn urn, final ResolutionStrategySupport support )
         throws ModelResolutionException {
      return materialize( delegate.apply( urn, support ) );
   }

   private AspectModelFile materialize( final AspectModelFile file ) {
      if ( "file".equals( file.sourceUri().getScheme() ) ) {
         return file;
      }

      final Path path = Path.of( file.sourceUri().getPath() );
      final int segments = path.getNameCount();
      final String source = ( config.repository().owner() + "-" + config.repository().repository() + "-"
            + config.repository().branchOrTag().name() ).replaceAll( "[^\\w.-]", "_" );
      final String uniqueName = "github-" + source + "-" + path.getName( segments - 3 ) + "-" + path.getName( segments - 2 ) + "-"
            + path.getFileName();
      final Path localFile = ExternalModelFileCache.materialize( uniqueName, file.sourceRepresentation() );
      return RawAspectModelFileBuilder.builder()
            .sourceRepresentation( file.sourceRepresentation() )
            .sourceModel( file.sourceModel() )
            .sourceUri( localFile.toUri() )
            .build();
   }

   @Override
   public Stream<URI> listContents() {
      return delegate.listContents();
   }

   @Override
   public Stream<URI> listContentsForNamespace( final AspectModelUrn namespace ) {
      return delegate.listContentsForNamespace( namespace );
   }

   @Override
   public Stream<AspectModelFile> loadContents() {
      final GitHubStrategy refreshedGithubStrategy = new GitHubStrategy( config );
      final List<AspectModelFile> files = refreshedGithubStrategy.loadContents().map( this::materialize ).toList();
      delegate = refreshedGithubStrategy;
      return files.stream();
   }

   @Override
   public Stream<AspectModelFile> loadContentsForNamespace( final AspectModelUrn namespace ) {
      return delegate.loadContentsForNamespace( namespace ).map( this::materialize );
   }

   @Override
   public String toString() {
      return "GitHub repository " + config.repository().owner() + "/" + config.repository().repository();
   }
}

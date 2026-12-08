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

package org.eclipse.esmf.aspectmodel.resolver.github;

import java.net.URI;
import java.net.URL;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.eclipse.esmf.aspectmodel.AspectModelFile;
import org.eclipse.esmf.aspectmodel.resolver.ResolutionStrategy;
import org.eclipse.esmf.aspectmodel.resolver.ResolutionStrategySupport;
import org.eclipse.esmf.aspectmodel.resolver.exceptions.ModelResolutionException;
import org.eclipse.esmf.aspectmodel.resolver.modelfile.RawAspectModelFileBuilder;
import org.eclipse.esmf.aspectmodel.urn.AspectModelUrn;
import org.eclipse.esmf.util.download.Download;
import org.eclipse.esmf.util.download.DownloadException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Resolves models from a GitHub repository and materializes them as local files, so that they can
 * be opened by the client.
 * Before the repository archive is downloaded again, the commit that the configured ref points to
 * is checked. If it did not change, the previously loaded contents are reused.
 */
public class GithubMaterializingStrategy implements ResolutionStrategy {
   private static final Logger LOG = LoggerFactory.getLogger( GithubMaterializingStrategy.class );

   private final GithubModelSourceConfig config;
   private final Supplier<ResolutionStrategy> strategyFactory;
   private final URL commitLocation;
   private final Download download;
   private volatile ResolutionStrategy delegate;
   private List<AspectModelFile> loadedFiles;
   private Optional<String> loadedRevision = Optional.empty();
   private String latestRevision;
   private String latestRevisionEtag;

   public GithubMaterializingStrategy( final GithubModelSourceConfig config ) {
      this( config, () -> new GitHubStrategy( config ), config.repository().commitLocation(),
            new Download( config.proxyConfig() ) );
   }

   GithubMaterializingStrategy( final GithubModelSourceConfig config, final Supplier<ResolutionStrategy> strategyFactory,
         final URL commitLocation, final Download download ) {
      this.config = config;
      this.strategyFactory = strategyFactory;
      this.commitLocation = commitLocation;
      this.download = download;
   }

   @Override
   public AspectModelFile apply( final AspectModelUrn urn, final ResolutionStrategySupport support )
         throws ModelResolutionException {
      final ResolutionStrategy strategy;
      try {
         strategy = currentDelegate();
      } catch ( final ModelResolutionException exception ) {
         throw exception;
      } catch ( final Exception exception ) {
         throw new ModelResolutionException( "Failed to load models from " + this, exception );
      }
      return materialize( strategy.apply( urn, support ) );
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
      return currentDelegate().listContents();
   }

   @Override
   public Stream<URI> listContentsForNamespace( final AspectModelUrn namespace ) {
      return currentDelegate().listContentsForNamespace( namespace );
   }

   @Override
   public synchronized Stream<AspectModelFile> loadContents() {
      final Optional<String> currentRevision = latestRevision();
      if ( loadedFiles != null ) {
         if ( currentRevision.isEmpty() ) {
            LOG.warn( "[github] could not determine latest revision of {}, reusing cached revision ({})",
                  config.repository().repository(), loadedRevision.orElse( "unknown" ) );
            return loadedFiles.stream();
         }
         if ( currentRevision.equals( loadedRevision ) ) {
            LOG.info( "[github] cached revision of {} is already latest ({})", config.repository().repository(), currentRevision );
            return loadedFiles.stream();
         }
      }
      LOG.info( "[github] cached revision for {} is outdated, updating (cached {} vs latest {})", config.repository().repository(),
            loadedRevision, currentRevision );
      final ResolutionStrategy refreshedStrategy = strategyFactory.get();
      final List<AspectModelFile> files = refreshedStrategy.loadContents().map( this::materialize ).toList();
      loadedFiles = files;
      loadedRevision = currentRevision;
      delegate = refreshedStrategy;
      return files.stream();
   }

   private ResolutionStrategy currentDelegate() {
      final ResolutionStrategy current = delegate;
      if ( current != null ) {
         return current;
      }
      synchronized ( this ) {
         if ( delegate == null ) {
            loadContents();
         }
         return delegate;
      }
   }

   private Optional<String> latestRevision() {
      final Map<String, String> headers = new HashMap<>();
      headers.put( "Accept", "application/vnd.github.sha" );
      headers.put( "X-GitHub-Api-Version", "2022-11-28" );
      if ( config.token() != null ) {
         headers.put( "Authorization", "Bearer " + config.token() );
      }
      if ( latestRevisionEtag != null && latestRevision != null ) {
         headers.put( "If-None-Match", latestRevisionEtag );
      }
      try {
         final HttpResponse<byte[]> response = download.downloadFileAsResponse( commitLocation, headers );
         if ( response.statusCode() == 304 && latestRevision != null ) {
            return Optional.of( latestRevision );
         }
         if ( response.statusCode() >= 200 && response.statusCode() < 300 ) {
            latestRevision = new String( response.body(), StandardCharsets.UTF_8 ).trim();
            latestRevisionEtag = response.headers().firstValue( "ETag" ).orElse( null );
            return Optional.of( latestRevision );
         }
         LOG.debug( "[github] could not determine revision of {} (status code: {})", commitLocation, response.statusCode() );
      } catch ( final DownloadException exception ) {
         LOG.debug( "[github] could not determine revision of {}: {}", commitLocation, exception.getMessage() );
      }
      return Optional.empty();
   }

   @Override
   public Stream<AspectModelFile> loadContentsForNamespace( final AspectModelUrn namespace ) {
      return currentDelegate().loadContentsForNamespace( namespace ).map( this::materialize );
   }

   @Override
   public String toString() {
      return "GitHub repository " + config.repository().owner() + "/" + config.repository().repository();
   }
}

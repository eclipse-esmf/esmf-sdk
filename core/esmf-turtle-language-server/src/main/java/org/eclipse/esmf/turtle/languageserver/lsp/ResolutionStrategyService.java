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

package org.eclipse.esmf.turtle.languageserver.lsp;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.esmf.aspectmodel.resolver.EitherStrategy;
import org.eclipse.esmf.aspectmodel.resolver.FileSystemStrategy;
import org.eclipse.esmf.aspectmodel.resolver.ResolutionStrategy;
import org.eclipse.esmf.aspectmodel.resolver.fs.FlatModelsRoot;
import org.eclipse.esmf.aspectmodel.resolver.fs.StructuredModelsRoot;
import org.eclipse.esmf.aspectmodel.resolver.github.GithubModelSourceConfig;
import org.eclipse.esmf.aspectmodel.service.ExtensionService;
import org.eclipse.esmf.turtle.languageserver.aspect.MetaModelStrategy;
import org.eclipse.esmf.aspectmodel.resolver.github.GithubMaterializingStrategy;
import org.eclipse.esmf.aspectmodel.resolver.github.DocumentUriResolver;
import org.eclipse.esmf.turtle.languageserver.lsp.config.GithubResolutionConfiguration;
import org.eclipse.esmf.turtle.languageserver.lsp.config.LspModelResolutionConfigurationParser;
import org.eclipse.esmf.turtle.languageserver.lsp.text.ParsedDocument;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ResolutionStrategyService {
   private static final Logger LOG = LoggerFactory.getLogger( ResolutionStrategyService.class );

   private final GithubResolutionConfiguration githubConfiguration = new GithubResolutionConfiguration();
   private final MetaModelStrategy metaModelStrategy = new MetaModelStrategy();
   private final Map<GithubModelSourceConfig, ResolutionStrategy> githubStrategyCache = new ConcurrentHashMap<>();

   public void applyConfigurationChange( final Object settings ) {
      final List<GithubModelSourceConfig> repositories = LspModelResolutionConfigurationParser.parse( settings );
      githubConfiguration.update( repositories );
      // Drop cached strategies for repositories that are no longer configured (or whose token/branch/etc.
      // changed, which yields a different config key), so we don't keep serving stale downloads.
      githubStrategyCache.keySet().retainAll( new HashSet<>( repositories ) );
      LOG.debug( "[resolution-strategy-service] GitHub configuration updated: {} repositories configured", repositories.size() );
   }

   public ResolutionStrategy buildResolutionStrategyForDocument( final ParsedDocument parsedDocument ) {
      final List<ResolutionStrategy> strategies = new ArrayList<>();
      DocumentUriResolver.localFilePath( parsedDocument.getUri() ).map( Path::getParent ).ifPresent( documentDirectory -> {
         final Path namespaceDirectory = documentDirectory.getParent();
         if ( namespaceDirectory != null && namespaceDirectory.getParent() != null ) {
            strategies.add( new FileSystemStrategy( new StructuredModelsRoot( namespaceDirectory.getParent() ) ) );
         }
         strategies.add( new FileSystemStrategy( new FlatModelsRoot( documentDirectory ) ) );
      } );
      strategies.addAll( externalStrategies() );
      return new EitherStrategy( strategies );
   }

   public List<ResolutionStrategy> externalStrategies() {
      final List<ResolutionStrategy> strategies = new ArrayList<>();
      strategies.add( metaModelStrategy );
      strategies.addAll( ExtensionService.getResolutionStrategies() );
      for ( final GithubModelSourceConfig repository : githubConfiguration.repositories() ) {
         strategies.add( githubStrategyCache.computeIfAbsent( repository, GithubMaterializingStrategy::new ) );
      }
      return strategies;
   }
}

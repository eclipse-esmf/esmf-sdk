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

package org.eclipse.esmf.turtle.languageserver.lsp.workspace;

import org.eclipse.esmf.turtle.languageserver.turtle.index.ExternalIndexService;
import org.eclipse.esmf.turtle.languageserver.turtle.index.WorkspaceIndexService;
import org.eclipse.esmf.turtle.languageserver.lsp.ResolutionStrategyService;

import org.eclipse.lsp4j.DidChangeConfigurationParams;
import org.eclipse.lsp4j.DidChangeWatchedFilesParams;
import org.eclipse.lsp4j.services.WorkspaceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class TurtleWorkspaceService implements WorkspaceService {
   private static final Logger LOG = LoggerFactory.getLogger( TurtleWorkspaceService.class );

   private final ResolutionStrategyService resolutionStrategyService;
   private final WorkspaceIndexService workspaceIndexService;
   private final ExternalIndexService externalIndexService;

   public TurtleWorkspaceService( final ResolutionStrategyService resolutionStrategyService,
         final WorkspaceIndexService workspaceIndexService, final ExternalIndexService externalIndexService ) {
      this.resolutionStrategyService = resolutionStrategyService;
      this.workspaceIndexService = workspaceIndexService;
      this.externalIndexService = externalIndexService;
   }

   @Override
   public void didChangeConfiguration( final DidChangeConfigurationParams params ) {
      LOG.debug( "[didChangeConfiguration] received configuration change notification" );
      resolutionStrategyService.applyConfigurationChange( params.getSettings() );
      externalIndexService.requestRefresh();
   }

   @Override
   public void didChangeWatchedFiles( final DidChangeWatchedFilesParams params ) {
      workspaceIndexService.didChangeWatchedFiles( params.getChanges() );
   }
}

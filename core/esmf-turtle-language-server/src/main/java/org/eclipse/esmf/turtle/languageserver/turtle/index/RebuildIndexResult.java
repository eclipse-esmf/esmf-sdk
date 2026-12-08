/*
 * Copyright (c) 2026 Robert Bosch Manufacturing Solutions GmbH, Germany. All rights reserved.
 */

package org.eclipse.esmf.turtle.languageserver.turtle.index;

/**
 * Result of the {@code turtle/index/rebuild} request.
 *
 * @param workspaceFiles number of indexed model files of the workspace folders
 * @param externalFiles number of indexed model files of the external resolution strategies
 */
public record RebuildIndexResult(
      int workspaceFiles, int externalFiles
) {}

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

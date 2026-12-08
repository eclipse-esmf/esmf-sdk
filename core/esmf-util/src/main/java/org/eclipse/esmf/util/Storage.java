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

package org.eclipse.esmf.util;

import java.nio.file.Path;

import net.harawata.appdirs.AppDirsFactory;

public class Storage {
   public static final Path ESMF_CACHE_DIR = Path.of( AppDirsFactory.getInstance().getUserCacheDir( "esmf", "1", "esmf" ) );
   public static final Path ESMF_DATA_DIR = Path.of( AppDirsFactory.getInstance().getUserDataDir( "esmf", "1", "esmf" ) );

   private Storage() {}
}

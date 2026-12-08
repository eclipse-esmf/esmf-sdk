/*
 * Copyright (c) 2026 Robert Bosch Manufacturing Solutions GmbH, Germany. All rights reserved.
 */

package org.eclipse.esmf.util;

import java.nio.file.Path;

import net.harawata.appdirs.AppDirsFactory;

public class Storage {
   public static final Path ESMF_CACHE_DIR = Path.of( AppDirsFactory.getInstance().getUserCacheDir( "esmf", "1", "esmf" ) );
   public static final Path ESMF_DATA_DIR = Path.of( AppDirsFactory.getInstance().getUserDataDir( "esmf", "1", "esmf" ) );

   private Storage() {}
}

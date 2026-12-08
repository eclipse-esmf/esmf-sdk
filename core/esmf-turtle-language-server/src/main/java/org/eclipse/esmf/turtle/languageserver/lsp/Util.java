/*
 * Copyright (c) 2026 Robert Bosch Manufacturing Solutions GmbH, Germany. All rights reserved.
 */

package org.eclipse.esmf.turtle.languageserver.lsp;

import org.eclipse.esmf.aspectmodel.Location;

import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;

public final class Util {
   private Util() {}

   public static Range toRange( final Location location ) {
      return new Range( new Position( location.fromLine(), location.fromColumn() ),
            new Position( location.toLine(), location.toColumn() ) );
   }
}

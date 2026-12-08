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

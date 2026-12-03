/*
 * Copyright (c) 2023 Robert Bosch Manufacturing Solutions GmbH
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

package org.eclipse.esmf.exception;

import java.io.Serial;

public class SubCommandException extends RuntimeException {
   @Serial
   private static final long serialVersionUID = -2996242507524612912L;

   private final String subCommandName;

   public SubCommandException( final String subCommandName ) {
      this.subCommandName = subCommandName;
   }

   public String getSubCommandName() {
      return subCommandName;
   }
}

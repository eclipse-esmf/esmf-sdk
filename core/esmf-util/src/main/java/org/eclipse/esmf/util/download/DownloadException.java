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

package org.eclipse.esmf.util.download;

import java.io.Serial;

public class DownloadException extends RuntimeException {
   @Serial
   private static final long serialVersionUID = -7347723264387881321L;

   public DownloadException( final String message ) {
      super( message );
   }

   public DownloadException( final String message, final Throwable cause ) {
      super( message, cause );
   }
}

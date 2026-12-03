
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
package org.eclipse.esmf.aspectmodel.generator.json.testclasses;

import java.util.Objects;

import org.eclipse.esmf.metamodel.datatype.LangString;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Generated class for AspectWithMultiLanguageText. */
@SuppressWarnings( { "all", "overrides" } )
public class AspectWithMultiLanguageText {
   private LangString prop;

   @JsonCreator
   public AspectWithMultiLanguageText( @JsonProperty( value = "prop" ) LangString prop ) {
      this.prop = prop;
   }

   /**
    * Returns prop
    *
    * @return {@link #prop}
    */
   public LangString getProp() {
      return this.prop;
   }

   @Override
   public boolean equals( final Object o ) {
      if ( this == o ) {
         return true;
      }
      if ( o == null || getClass() != o.getClass() ) {
         return false;
      }
      final AspectWithMultiLanguageText that = (AspectWithMultiLanguageText) o;
      return Objects.equals( prop, that.prop );
   }
}

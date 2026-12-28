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

package org.eclipse.esmf;

import java.io.BufferedInputStream;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.eclipse.esmf.util.process.ProcessLauncher;
import org.eclipse.esmf.samm.KnownVersion;
import org.eclipse.esmf.test.InvalidTestAspect;
import org.eclipse.esmf.test.OrderingTestAspect;
import org.eclipse.esmf.test.TestAspect;
import org.eclipse.esmf.test.TestModel;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import org.apache.jena.shared.LockMRSW;
import org.apache.jena.sparql.core.mem.PMapQuadTable;
import org.apache.tika.detect.DefaultDetector;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.mime.MediaType;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.parser.ParseContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.condition.OS;
import org.slf4j.LoggerFactory;

abstract class SammCliAbstractTest {
   protected static final String VALIDATION_MODELS_ROOT =
         Path.of( System.getProperty( "user.dir" ), "src", "test", "resources", "validation" ).toString();
   // Models without any validation findings
   protected static final String VALID_INPUT_FILE = validationModel( "Vehicle.ttl" );
   protected static final String SECOND_VALID_INPUT_FILE = validationModel( "Machine.ttl" );
   protected static final String VALID_INPUT_URN = "urn:samm:org.eclipse.esmf.test.validation:1.0.0#Vehicle";

   protected ProcessLauncher<?> sammCli = getCli();
   protected final TestModel testModel = TestAspect.ASPECT_WITH_ENTITY;
   protected final String defaultInputFile = inputFile( testModel ).getAbsolutePath();
   protected final String defaultInputUrn = testModel.getUrn().toString();
   protected final String defaultModelsRoot = inputFile( testModel ).toPath().getParent().getParent().getParent().toFile()
         .getAbsolutePath();

   @BeforeAll
   static void beforeAll() {
      final LoggerContext loggerContext = (LoggerContext) LoggerFactory.getILoggerFactory();
      Stream.of( LockMRSW.class, PMapQuadTable.class ).forEach( loggerClass -> {
         final Logger logger = loggerContext.getLogger( loggerClass );
         logger.setLevel( Level.OFF );
      } );
   }

   /**
    * Returns the File object for a test namespace package file
    */
   protected static File inputFile( final String filename ) {
      final String resourcePath = String.format( "%s/../../core/esmf-test-aspect-models/src/main/resources/packages/%s",
            System.getProperty( "user.dir" ), filename );
      try {
         return new File( resourcePath ).getCanonicalFile();
      } catch ( final IOException exception ) {
         throw new RuntimeException( exception );
      }
   }

   /**
    * Returns the File object for a test model file
    */
   protected static File inputFile( final TestModel testModel ) {
      final boolean isValid = !( testModel instanceof InvalidTestAspect );
      final boolean isOrdering = testModel instanceof OrderingTestAspect;

      final String resourcePath;
      if ( isOrdering ) {
         resourcePath = String.format(
               "%s/../../core/esmf-test-aspect-models/src/main/resources/valid/org.eclipse.esmf.test.ordering/1.0.0/%s.ttl",
               System.getProperty( "user.dir" ), testModel.getName() );
      } else {
         resourcePath = String.format(
               "%s/../../core/esmf-test-aspect-models/src/main/resources/%s/org.eclipse.esmf.test/1.0.0/%s.ttl",
               System.getProperty( "user.dir" ), isValid ? "valid" : "invalid", testModel.getName() );
      }

      try {
         return new File( resourcePath ).getCanonicalFile();
      } catch ( final IOException e ) {
         throw new RuntimeException( e );
      }
   }

   /**
    * Returns the path of a model that is only used to test the validate command
    */
   protected static String validationModel( final String filename ) {
      return Path.of( VALIDATION_MODELS_ROOT, "org.eclipse.esmf.test.validation", "1.0.0", filename ).toString();
   }

   /**
    * Given a file name, returns the File object for this file inside the temporary directory
    */
   protected File outputFile( final Path outputDirectory, final String filename ) {
      return outputDirectory.toAbsolutePath().resolve( filename ).toFile();
   }

   protected static void writeToFile( final File file, final String content ) {
      try {
         final BufferedWriter writer = new BufferedWriter( new FileWriter( file ) );
         writer.write( content );
         writer.close();
      } catch ( final IOException e ) {
         throw new RuntimeException( e );
      }
   }

   protected MediaType contentType( final byte[] input ) {
      final Metadata metadata = new Metadata();
      try ( final BufferedInputStream bufferedInputStream = new BufferedInputStream( new ByteArrayInputStream( input ) );
            final TikaInputStream tikaInputStream = TikaInputStream.get( bufferedInputStream, metadata ) ) {
         return new DefaultDetector().detect( tikaInputStream, metadata, new ParseContext() );
      } catch ( final IOException exception ) {
         throw new RuntimeException( exception );
      }
   }

   protected static MediaType contentType( final File file ) {
      final Metadata metadata = new Metadata();
      try ( final TikaInputStream tikaInputStream = TikaInputStream.get( file.toPath(), metadata ) ) {
         return new DefaultDetector().detect( tikaInputStream, metadata, new ParseContext() );
      } catch ( final IOException exception ) {
         throw new RuntimeException( exception );
      }
   }

   protected static String resolverCommand() {
      // Note that the following code must not use .class/.getClass()/.getClassLoader() but only operate
      // on the file system level,
      // since otherwise it will break when running the test suite from the maven build (where tests are
      // run from the jar and resources
      // are not resolved to the file system but to the jar)
      try {
         final String resolverScript = new File(
               System.getProperty( "user.dir" ) + "/target/test-classes/model_resolver" + ( OS.WINDOWS.isCurrentOs()
                     ? ".bat"
                     : ".sh" ) ).getCanonicalPath();
         final String modelsRoot = new File( System.getProperty( "user.dir" ) + "/target/classes/valid" ).getCanonicalPath();
         final String metaModelVersion = KnownVersion.getLatest().toString().toLowerCase();
         return resolverScript + ' ' + modelsRoot + ' ' + metaModelVersion;
      } catch ( final IOException exception ) {
         throw new RuntimeException( exception );
      }
   }

   protected abstract ProcessLauncher<?> getCli();
}

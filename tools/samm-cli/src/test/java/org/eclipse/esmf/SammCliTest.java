/*
 * Copyright (c) 2025 Robert Bosch Manufacturing Solutions GmbH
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

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.io.LocalInputFile;
import org.apache.tika.mime.MediaType;

import org.eclipse.esmf.aspectmodel.generator.jsonschema.AspectModelJsonSchemaGenerator;
import org.eclipse.esmf.aspectmodel.urn.AspectModelUrn;
import org.eclipse.esmf.aspectmodel.validation.InvalidSyntaxViolation;
import org.eclipse.esmf.metamodel.Aspect;
import org.eclipse.esmf.test.InvalidTestAspect;
import org.eclipse.esmf.test.OrderingTestAspect;
import org.eclipse.esmf.test.TestAspect;
import org.eclipse.esmf.test.TestModel;
import org.eclipse.esmf.test.TestResources;
import org.eclipse.esmf.test.TestSharedModel;
import org.eclipse.esmf.util.process.ProcessLauncher;
import org.eclipse.esmf.util.process.ProcessLauncher.ExecutionResult;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The tests for the CLI that are executed by Maven Surefire. They work using the
 * {@link MainClassProcessLauncher}, i.e. directly call the main function in {@link SammCli}.
 */
@ExtendWith( LogExtension.class )
@TestInstance( TestInstance.Lifecycle.PER_CLASS )
class SammCliTest extends SammCliAbstractTest {
   @Override
   protected ProcessLauncher<?> getCli() {
      return new MainClassProcessLauncher( SammCli.class,
            List.of( "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8" ),
            argument -> !"-XX:ThreadPriorityPolicy=1".equals( argument ) && !argument.startsWith( "-agentlib:jdwp" ), true
      );
   }

   @Test
   void testNoArgs() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color" );
      assertThat( result.stdout() ).contains( "Usage:" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testVersion() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "--version" );
      assertThat( result.stdout() ).contains( "Version:" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectWithoutSubcommand() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect" );
      assertThat( result.exitStatus() ).isEqualTo( 2 );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).contains( "Missing required parameter" );
   }

   @Test
   void testWrongArgs() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "-i", "doesnotexist" );
      assertThat( result.exitStatus() ).isEqualTo( 2 );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).contains( "Unknown options" );
   }

   @Test
   void testNonExistingFile() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", defaultInputFile + 'x', "validate" );
      assertThat( result.stdout() ).isEqualTo( "Validating " + defaultInputFile + "x - " );
      assertThat( result.stderr() ).contains( "File not found" );
      assertThat( result.stderr() ).doesNotContain( "CommandException" );
   }

   @Test
   void testNonExistingFileWithDebugLogLevel() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", defaultInputFile + 'x', "validate", "-vvv" );
      assertThat( result.stdout() ).isEqualTo( "Validating " + defaultInputFile + "x - " );
      assertThat( result.stderr() ).contains( "File not found" );
      assertThat( result.stderr() ).contains( "CommandException" );
   }

   @Test
   void testSubCommandWithoutRequiredInput() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", defaultInputFile, "to" );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).contains( "This command needs a subcommand" );
      assertThat( result.stderr() ).doesNotContain( "CommandException" );
   }

   @Test
   void testHelp() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "help" );
      assertThat( result.stdout() ).contains( "Usage:" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testSubCommandHelp() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "help", "aspect", "prettyprint" );
      assertThat( result.stdout() ).contains( "Usage:" );
      assertThat( result.stdout() ).contains( "--overwrite" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testSubSubCommandHelp() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "help", "aspect", "to", "svg" );
      assertThat( result.stdout() ).contains( "Usage:" );
      assertThat( result.stdout() ).contains( "--language" );
      assertThat( result.stderr() ).isEmpty();
   }


   @Test
   void testAspectPrettyPrintToFile( @TempDir final Path outputDirectory ) {
      final File targetFile = outputFile( outputDirectory, "output.ttl" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "prettyprint", "-o",
            targetFile.getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( targetFile ).exists();
      assertThat( targetFile ).content().contains( "@prefix" );
   }

   @Test
   void testAspectPrettyPrintToStdout() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "prettyprint" );
      assertThat( result.stdout() ).contains( "@prefix" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectFromUrnPrettyPrintToStdout() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputUrn, "prettyprint",
            "--models-root", defaultModelsRoot );
      assertThat( result.stdout() ).contains( "@prefix" );
      assertThat( result.stderr() ).isEmpty();
   }

   /**
    * This test makes sure that also files without a samm:Aspect declaration can be pretty printed.
    */
   @ParameterizedTest
   @ValueSource( strings = { "TestEntityWithCollection", "testCollectionProperty", "TestCollection" } )
   void testSharedFileFromUrnPrettyPrintToStdout( final String elementName ) {
      final String urn = TestSharedModel.TEST_NAMESPACE + elementName;
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", urn, "prettyprint",
            "--models-root", defaultModelsRoot );
      assertThat( result.stdout() ).contains( "@prefix" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectPrettyPrintOverwrite( @TempDir final Path outputDirectory ) throws IOException {
      final File targetFile = outputFile( outputDirectory, "output.ttl" );
      FileUtils.copyFile( new File( defaultInputFile ), targetFile );
      assertThat( targetFile ).content().contains( "@prefix xsd:" );

      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", targetFile.getAbsolutePath(), "prettyprint",
            "--overwrite" );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( targetFile ).exists();
      assertThat( targetFile ).content().contains( "@prefix" );
      // The xsd prefix is not actually used in the file, so it is removed by the pretty printer
      assertThat( targetFile ).content().doesNotContain( "@prefix xsd:" );
   }

   @Test
   void testAspectValidateValidModel() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", VALID_INPUT_FILE, "validate" );
      assertThat( result.stdout() ).isEqualTo( "Validating " + VALID_INPUT_FILE + " - ✔" + System.lineSeparator() );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectValidatePrintsInfoFindings() {
      final String input = validationModel( "BestPracticeFindings.ttl" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", input, "validate" );
      assertThat( result.stdout() ).startsWith( "Validating " + input + " - ✔" + System.lineSeparator() );
      assertThat( result.stdout().lines() ).filteredOn( line -> line.contains( "INFO_NAMING_BEST_PRACTICES" ) ).satisfiesExactly(
            line -> assertThat( line ).contains( "INFO at line 16 ", "Name 'VehicleURL' should use camel case for acronyms" ),
            line -> assertThat( line ).contains( "INFO at line 21 ", "Name 'colorProperty' should not contain" ),
            line -> assertThat( line ).contains( "INFO at line 22 ", "Description should end with a period" ),
            line -> assertThat( line ).contains( "INFO at line 22 ", "Description should start with an uppercase letter" ) );
      assertThat( result.stdout() ).doesNotContain( "Error at line" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectValidateFailsForNamingConventionErrors() {
      final File model = inputFile( TestAspect.ASPECT_WITH_MULTIPLE_ENTITIES_SAME_EXTEND );
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", model.getAbsolutePath(), "validate" );
      assertThat( result.exitStatus() ).isEqualTo( 1 );
      assertThat( result.stdout() ).contains( "ERR_NAMING_CONVENTION" ).doesNotContain( "✔" );
   }

   @Test
   void testAspectValidateMultipleFiles() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect",
            VALID_INPUT_FILE, SECOND_VALID_INPUT_FILE, VALID_INPUT_FILE, "validate" );
      assertThat( result.stdout().lines().toList() ).containsExactly(
            "Validating " + VALID_INPUT_FILE + " - ✔", "Validating " + SECOND_VALID_INPUT_FILE + " - ✔",
            "Validating " + VALID_INPUT_FILE + " - ✔" );
      assertThat( result.stderr() ).isEmpty();
   }


   @Test
   void testAspectValidateMultipleFilesWithOverlappingModelsRoot( @TempDir final Path tmp ) throws IOException {
      final Path versionDir = Files.createDirectories( tmp.resolve( "org.eclipse.esmf.test.validation/1.0.0" ) );
      final Path first = Files.copy( Path.of( VALID_INPUT_FILE ), versionDir.resolve( "First.ttl" ) );
      final Path second = Files.copy( Path.of( SECOND_VALID_INPUT_FILE ), versionDir.resolve( "Second.ttl" ) );
      Files.copy( inputFile( InvalidTestAspect.INVALID_SYNTAX ).toPath(), versionDir.resolve( "Unselected.ttl" ) );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect",
            first.toString(), second.toString(), "validate", "--models-root", tmp.toString() );
      assertThat( result.stdout().lines().toList() ).containsExactly(
            "Validating " + first + " - ✔", "Validating " + second + " - ✔" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectValidateMultipleFilesWithDuplicateDefinitions( @TempDir final Path tmp ) throws IOException {
      final Path first = Files.copy( Path.of( VALID_INPUT_FILE ), tmp.resolve( "First.ttl" ) );
      final Path second = Files.copy( Path.of( VALID_INPUT_FILE ), tmp.resolve( "Second.ttl" ) );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect",
            first.toString(), second.toString(), "validate" );
      assertThat( result.stdout() ).doesNotContain( "Duplicate definition" );
      assertThat( result.stdout().lines().toList() ).containsExactly(
            "Validating " + first + " - ✔", "Validating " + second + " - ✔" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectValidateMultipleFilesWithMissingFile() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect",
            defaultInputFile + 'x', defaultInputFile, "validate" );
      assertThat( result.exitStatus() ).isEqualTo( 1 );
      assertThat( result.stdout() ).isEqualTo( "Validating " + defaultInputFile + "x - " );
      assertThat( result.stderr() ).contains( "File not found" );
   }

   @Test
   void testAspectValidateMultipleInputsWithUrn() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect",
            VALID_INPUT_FILE, VALID_INPUT_URN, "validate", "--models-root", VALIDATION_MODELS_ROOT );
      assertThat( result.stdout().lines().toList() ).containsExactly(
            "Validating " + VALID_INPUT_FILE + " - ✔", "Validating " + VALID_INPUT_URN + " - ✔" );
      assertThat( result.stderr() ).isEmpty();
   }

   @ParameterizedTest
   @ValueSource( strings = { "validate", "to svg", "prettyprint", "usage" } )
   void testAspectRejectsDirectoryInput( final String command, @TempDir final Path tmp ) {
      final List<String> arguments = new ArrayList<>( List.of( "--disable-color", "aspect", tmp.toString() ) );
      arguments.addAll( List.of( command.split( " " ) ) );
      final ExecutionResult result = sammCli.apply( arguments.toArray( String[]::new ) );
      assertThat( result.exitStatus() ).isEqualTo( 1 );
      assertThat( result.stderr() ).contains( "Directory input is not supported" );
   }

   @ParameterizedTest
   @ValueSource( strings = { "to svg", "prettyprint", "usage" } )
   void testAspectRejectsMultipleInputsForOtherCommands( final String command ) {
      final List<String> arguments = new ArrayList<>( List.of( "--disable-color", "aspect", defaultInputFile, defaultInputFile ) );
      arguments.addAll( List.of( command.split( " " ) ) );
      final ExecutionResult result = sammCli.apply( arguments.toArray( String[]::new ) );
      assertThat( result.exitStatus() ).isEqualTo( 1 );
      assertThat( result.stderr() ).contains( "Multiple inputs are only supported by 'validate'" );
   }

   @Test
   void testAspectFromUrnValidateValidModel() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", VALID_INPUT_URN, "validate", "--models-root",
            VALIDATION_MODELS_ROOT );
      assertThat( result.stdout() ).isEqualTo( "Validating " + VALID_INPUT_URN + " - ✔" + System.lineSeparator() );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectValidateFromUrnWithoutModelsRoot() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", defaultInputUrn, "validate" );
      assertThat( result.exitStatus() ).isEqualTo( 1 );
      assertThat( result.stdout() ).contains( "Validating " + defaultInputUrn + " - ", "at least one models root directory" )
            .doesNotContain( "✔" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectValidateInvalidUrnInputPreservesReportAndStopsEarly() {
      final File invalidInput = inputFile( InvalidTestAspect.INVALID_SYNTAX );
      final String modelsRoot = invalidInput.getParentFile().getParentFile().getParent();
      final String invalidUrn = InvalidTestAspect.INVALID_SYNTAX.getUrn().toString();
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", VALID_INPUT_FILE, invalidUrn,
            VALID_INPUT_FILE + 'x', "validate", "--models-root", modelsRoot, "--details" );
      assertThat( result.exitStatus() ).isEqualTo( 1 );
      assertThat( result.stdout() )
            .startsWith( "Validating " + VALID_INPUT_FILE + " - ✔"
                  + System.lineSeparator() + "Validating " + invalidUrn + " - " )
            .contains( InvalidSyntaxViolation.ERROR_CODE ).doesNotContain( VALID_INPUT_FILE + 'x' );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   @Disabled( "Temporarily disabled due to an issue under investigation in CI" )
   void testAspectFromGitHubWithFullUrlValidateModel() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect",
            "https://github.com/eclipse-esmf/esmf-sdk/blob/main/core/esmf-test-aspect-models/src/main/resources/valid/org.eclipse.esmf"
                  + ".test/1.0.0/AspectWithEntity.ttl",
            "validate" );
      assertThat( result.stdout() ).contains( "Validating https://github.com/", " - ✔" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   @Disabled( "Temporarily disabled due to an issue under investigation in CI" )
   void testAspectFromGitHubWithExplicitRepoValidateModel() {
      final String remoteModelsDirectory = "core/esmf-test-aspect-models/src/main/resources/valid";
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect",
            defaultInputUrn, "validate", "--github", "eclipse-esmf/esmf-sdk", "--github-directory", remoteModelsDirectory );
      assertThat( result.stdout() ).isEqualTo( "Validating " + defaultInputUrn + " - ✔" + System.lineSeparator() );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   @Disabled( "Temporarily disabled due to an issue under investigation in CI" )
   void testAspectFromGitHubButRepoNotActuallyContainingFile() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect",
            defaultInputUrn, "validate", "--github", "eclipse-esmf/esmf-parent" );
      assertThat( result.stdout() ).contains( "Repository does not contain any file that contains the element" );
      assertThat( result.stderr() ).isEmpty();
   }


   @Test
   void testAspectValidateWithRelativePath() {
      final File workingDirectory = new File( VALID_INPUT_FILE ).getParentFile();
      final String relativeFileName = '.' + File.separator + new File( VALID_INPUT_FILE ).getName();

      final ExecutionResult result = sammCli.apply( List.of( "--disable-color", "aspect", relativeFileName, "validate" ), Optional.empty(),
            workingDirectory );
      assertThat( result.stdout() ).isEqualTo( "Validating " + relativeFileName + " - ✔" + System.lineSeparator() );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   @DisabledOnOs( OS.WINDOWS )
   void testAspectValidateInvalidModel() {
      final File invalidModel = inputFile( InvalidTestAspect.INVALID_SYNTAX );
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", invalidModel.getAbsolutePath(), "validate" );
      assertThat( result.exitStatus() ).isEqualTo( 1 );
      assertThat( result.stderr() ).isEmpty();
      assertThat( result.stdout() ).contains( "Triples not terminated by DOT" );
   }

   @Test
   void testAspectValidateWithDetails() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", VALID_INPUT_FILE, "validate", "--details" );
      assertThat( result.stdout() ).isEqualTo( "Validating " + VALID_INPUT_FILE + " - ✔" + System.lineSeparator() );
      assertThat( result.stderr() ).isEmpty();

      final File invalidModel = inputFile( InvalidTestAspect.INVALID_SYNTAX );
      final ExecutionResult result2 = sammCli.apply( "--disable-color", "aspect", invalidModel.getAbsolutePath(), "validate", "--details" );
      assertThat( result2.exitStatus() ).isEqualTo( 1 );
      assertThat( result2.stderr() ).isEmpty();
      assertThat( result2.stdout() ).contains( InvalidSyntaxViolation.ERROR_CODE );
      assertThat( result2.stdout() ).contains( "line 17, column 4" );
      assertThat( result2.stdout() ).doesNotContain( "message=" );
   }

   @Test
   void testAspectValidateWithCustomResolver() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", VALID_INPUT_FILE, "validate",
            "--custom-resolver", resolverCommand() );
      assertThat( result.stdout() ).isEqualTo( "Validating " + VALID_INPUT_FILE + " - ✔" + System.lineSeparator() );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToAasXmlToFile( @TempDir final Path outputDirectory ) {
      final File targetFile = outputFile( outputDirectory, "output.xml" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "aas", "--format",
            "xml", "-o", targetFile.getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( targetFile ).exists();
      assertThat( targetFile ).content().startsWith( "<?xml" );
   }


   @Test
   void testAspectToAasXmlToStdout() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "aas", "--format",
            "xml" );
      assertThat( result.stdout() ).startsWith( "<?xml" );
      assertThat( result.stderr() ).isEmpty();
   }


   @Test
   void testAspectToAasAasxToFile( @TempDir final Path outputDirectory ) {
      final File targetFile = outputFile( outputDirectory, "output.aasx" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "aas", "--format",
            "aasx", "-o", targetFile.getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( targetFile ).exists();
      assertThat( contentType( targetFile ) ).isEqualTo( MediaType.application( "x-tika-ooxml" ) );
   }


   @Test
   void testAspectToAasAasxToStdout() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "aas", "--format",
            "aasx" );
      assertThat( result.stderr() ).isEmpty();
      assertThat( contentType( result.stdoutRaw() ) ).isEqualTo( MediaType.application( "x-tika-ooxml" ) );
   }

   @Test
   void testAspectToAasJsonToFile( @TempDir final Path outputDirectory ) {
      final File targetFile = outputFile( outputDirectory, "output.json" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "aas", "--format",
            "json", "-o",
            targetFile.getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( targetFile ).exists();
      assertThat( contentType( targetFile ) ).isEqualTo( MediaType.application( "json" ) );
   }

   @Test
   void testAspectToAasJsonToStdout() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "aas", "--format",
            "json" );
      assertThat( result.stderr() ).isEmpty();
      assertThat( contentType( result.stdoutRaw() ) ).isEqualTo( MediaType.text( "plain" ) );
   }


   @RepeatedTest( 10 )
   void testAspectToAasJsonToStdoutContentAspectUploadOrdering() {
      final String input = inputFile( OrderingTestAspect.ASPECT ).getAbsolutePath();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", input, "to", "aas", "--format",
            "xml" );
      assertThat( result.stderr() ).isEmpty();
      assertThat( result.stdout() )
            .contains( "<aas:id>urn:samm:org.eclipse.esmf.test.ordering:1.0.0#Aspect</aas:id>" )
            .doesNotContain( "<aas:id>urn:samm:org.eclipse.esmf.test.ordering.dependency:1.0.0#Aspect</aas:id>" );
   }

   @Test
   void testAasToAspectModel( @TempDir final Path outputDirectory ) {
      // First create the AAS XML file we want to read
      final File aasXmlFile = outputFile( outputDirectory, "output.xml" );
      final ExecutionResult generateAasXmlResult = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "aas",
            "--format", "xml", "-o", aasXmlFile.getAbsolutePath() );
      assertThat( generateAasXmlResult.stdout() ).isEmpty();
      assertThat( generateAasXmlResult.stderr() ).isEmpty();

      // Now the actual test, convert it to an Aspect Model
      final File outputDir = outputDirectory.toFile();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aas", aasXmlFile.getAbsolutePath(), "to", "aspect",
            "--output-directory", outputDir.getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();

      final File directory = outputDirectory.resolve( testModel.getUrn().getNamespaceMainPart() )
            .resolve( testModel.getUrn().getVersion() )
            .toFile();
      assertThat( directory ).exists();
      final String expectedAspectModelFileName = testModel.getName() + ".ttl";
      assertThat( directory ).isDirectoryContaining( file -> file.getName().equals( expectedAspectModelFileName ) );

      final File sourceFile = directory.toPath().resolve( expectedAspectModelFileName ).toFile();
      assertThat( sourceFile ).content().contains( ':' + testModel.getName() + " a samm:Aspect" );
   }

   @Test
   void testAasListSubmodels( @TempDir final Path outputDirectory ) {
      final File aasXmlFile = outputFile( outputDirectory, "output.xml" );
      final ExecutionResult generateAasXmlResult = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "aas",
            "--format", "xml", "-o", aasXmlFile.getAbsolutePath() );
      assertThat( generateAasXmlResult.stdout() ).isEmpty();
      assertThat( generateAasXmlResult.stderr() ).isEmpty();

      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aas", aasXmlFile.getAbsolutePath(), "list" );
      assertThat( result.stdout() ).isNotEmpty();
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAasToAspectModelWithSelectedSubmodels( @TempDir final Path outputDirectory ) {
      // First create the AAS XML file we want to read
      final File aasXmlFile = outputFile( outputDirectory, "output.xml" );
      final ExecutionResult generateAasXmlResult = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "aas",
            "--format", "xml", "-o", aasXmlFile.getAbsolutePath() );
      assertThat( generateAasXmlResult.stdout() ).isEmpty();
      assertThat( generateAasXmlResult.stderr() ).isEmpty();

      // Now the actual test, convert it to an Aspect Model
      final File outputDir = outputDirectory.toFile();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aas", aasXmlFile.getAbsolutePath(), "to", "aspect",
            "--output-directory", outputDir.getAbsolutePath(), "-s", "1" );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();

      final File directory = outputDirectory.resolve( testModel.getUrn().getNamespaceMainPart() )
            .resolve( testModel.getUrn().getVersion() )
            .toFile();
      assertThat( directory ).exists();
      final String expectedAspectModelFileName = testModel.getName() + ".ttl";
      assertThat( directory ).isDirectoryContaining( file -> file.getName().equals( expectedAspectModelFileName ) );

      final File sourceFile = directory.toPath().resolve( expectedAspectModelFileName ).toFile();
      assertThat( sourceFile ).content().contains( ':' + testModel.getName() + " a samm:Aspect" );
   }

   @Test
   void testAspectToHtmlWithDefaultLanguageToFile( @TempDir final Path outputDirectory ) {
      final File targetFile = outputFile( outputDirectory, "output.html" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "html", "-o",
            targetFile.getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( targetFile ).exists().content().contains( "<html" );
   }

   @Test
   void testAspectToHtmlWithGivenLanguageToFile( @TempDir final Path outputDirectory ) {
      final File targetFile = outputFile( outputDirectory, "output.html" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "html", "-o",
            targetFile.getAbsolutePath(), "--language",
            "en" );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( targetFile ).exists().content().contains( "<html" );
   }

   @Test
   void testAspectToHtmlToStdout() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "html" );
      assertThat( result.stdout() ).contains( "<html" );
      assertThat( result.stdout() ).doesNotContainPattern( "$[a-zA-Z]" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToHtmlWithCustomCss( @TempDir final Path outputDirectory ) {
      final String customCss = "h1 { color: #123456; }";
      final File customCssFile = outputFile( outputDirectory, "custom.css" );
      writeToFile( customCssFile, customCss );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "html", "--css",
            customCssFile.getAbsolutePath() );
      assertThat( result.stdout() ).contains( "<html" );
      assertThat( result.stdout() ).doesNotContainPattern( "$[a-zA-Z]" );
      assertThat( result.stdout() ).contains( customCss );
      assertThat( result.stderr() ).isEmpty();
   }

   @RepeatedTest( 10 )
   void testAspectToHtmlToStdoutContentAspectUploadOrdering() {
      final String input = inputFile( OrderingTestAspect.ASPECT ).getAbsolutePath();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", input, "to", "html" );
      assertThat( result.stderr() ).isEmpty();
      assertThat( result.stdout() )
            .contains( "urn:samm:org.eclipse.esmf.test.ordering:1.0.0#Aspect" )
            .doesNotContain( "urn:samm:org.eclipse.esmf.test.ordering.dependency:1.0.0#Aspect" );
   }

   @Test
   void testAspectToJavaWithDefaultPackageName( @TempDir final Path outputDirectory ) {
      final File outputDir = outputDirectory.toFile();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "java",
            "--output-directory",
            outputDir.getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();

      final File directory = Paths.get( outputDir.getAbsolutePath(), "org", "eclipse", "esmf", "test" ).toFile();
      assertThat( directory ).exists();
      assertThat( directory ).isDirectoryContaining(
            file -> "AspectWithEntity.java".equals( file.getName() ) || "TestEntity.java".equals( file.getName() ) );

      final File sourceFile = directory.toPath().resolve( "AspectWithEntity.java" ).toFile();
      assertThat( sourceFile ).content().contains( "@JsonCreator" );
      assertThat( sourceFile ).content().contains( "import com.fasterxml.jackson.annotation.JsonCreator;" );
   }

   @Test
   void testAspectToJavaWithCustomPackageName( @TempDir final Path outputDirectory ) {
      final File outputDir = outputDirectory.toFile();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "java",
            "--output-directory", outputDir.getAbsolutePath(), "--package-name", "com.example.foo" );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();

      final File directory = Paths.get( outputDir.getAbsolutePath(), "com", "example", "foo" ).toFile();
      assertThat( directory ).exists();
      assertThat( directory ).isDirectoryContaining(
            file -> "AspectWithEntity.java".equals( file.getName() ) || "TestEntity.java".equals( file.getName() ) );
   }

   @Test
   void testAspectToJavaWithoutJacksonAnnotations( @TempDir final Path outputDirectory ) {
      final File outputDir = outputDirectory.toFile();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "java",
            "--output-directory", outputDir.getAbsolutePath(), "--no-jackson" );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();

      final File directory = Paths.get( outputDir.getAbsolutePath(), "org", "eclipse", "esmf", "test" ).toFile();
      assertThat( directory ).exists();
      assertThat( directory ).isDirectoryContaining(
            file -> "AspectWithEntity.java".equals( file.getName() ) || "TestEntity.java".equals( file.getName() ) );

      final File sourceFile = directory.toPath().resolve( "AspectWithEntity.java" ).toFile();
      assertThat( sourceFile ).content().doesNotContain( "@JsonCreator" );
      assertThat( sourceFile ).content().doesNotContain( "import com.fasterxml.jackson.annotation.JsonCreator;" );
   }

   @Test
   void testAspectToJavaWithDefaultPackageNameWithCustomResolver( @TempDir final Path outputDirectory ) {
      final File outputDir = outputDirectory.toFile();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "java",
            "--output-directory", outputDir.getAbsolutePath(), "--custom-resolver", resolverCommand() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();

      final File directory = Paths.get( outputDir.getAbsolutePath(), "org", "eclipse", "esmf", "test" ).toFile();
      assertThat( directory ).exists();
      assertThat( directory ).isDirectoryContaining(
            file -> "AspectWithEntity.java".equals( file.getName() ) || "TestEntity.java".equals( file.getName() ) );

      final File sourceFile = directory.toPath().resolve( "AspectWithEntity.java" ).toFile();
      assertThat( sourceFile ).content().contains( "@JsonCreator" );
      assertThat( sourceFile ).content().contains( "import com.fasterxml.jackson.annotation.JsonCreator;" );
   }

   @Test
   void testAspectToJavaWithCustomFileHeader( @TempDir final Path outputDirectory ) {
      final File outputDir = outputDirectory.toFile();
      final File templateLibraryFile = new File(
            System.getProperty( "user.dir" ) + "/../../core/esmf-aspect-model-java-generator/templates/test-macro-lib.vm" );

      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "java",
            "--output-directory", outputDir.getAbsolutePath(), "--execute-library-macros", "--template-library-file",
            templateLibraryFile.getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();

      final File directory = Paths.get( outputDir.getAbsolutePath(), "org", "eclipse", "esmf", "test" ).toFile();
      assertThat( directory ).exists();
      assertThat( directory ).isDirectoryContaining(
            file -> "AspectWithEntity.java".equals( file.getName() ) || "TestEntity.java".equals( file.getName() ) );

      final String expectedCopyright = String.format( "Copyright (c) %s Test Inc. All rights reserved", LocalDate.now().getYear() );
      final File sourceFile = directory.toPath().resolve( "AspectWithEntity.java" ).toFile();
      assertThat( sourceFile ).content().contains( expectedCopyright );
   }

   @Test
   void testAspectToJavaCustomMacroLibraryValidation( @TempDir final Path outputDirectory ) {
      final File outputDir = outputDirectory.toFile();
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", defaultInputFile, "to", "java", "--output-directory",
            outputDir.getAbsolutePath(), "--execute-library-macros" );
      assertThat( result.exitStatus() ).isEqualTo( 1 );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).contains( "Missing configuration. Please provide path to velocity template library file." );
   }

   @Test
   void testAspectToJavaWithSetters( @TempDir final Path outputDirectory ) {
      final File outputDir = outputDirectory.toFile();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "java",
            "--output-directory", outputDir.getAbsolutePath(), "--custom-resolver", resolverCommand(), "--enable-setters" );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();

      final File directory = Paths.get( outputDir.getAbsolutePath(), "org", "eclipse", "esmf", "test" ).toFile();
      assertThat( directory ).exists();
      assertThat( directory ).isDirectoryContaining(
            file -> "AspectWithEntity.java".equals( file.getName() ) || "TestEntity.java".equals( file.getName() ) );

      final File sourceFile = directory.toPath().resolve( "AspectWithEntity.java" ).toFile();
      assertThat( sourceFile ).content().contains( "public void setTestProperty(final TestEntity testProperty)" );
   }

   @Test
   void testAspectToJavaWithFluentSetters( @TempDir final Path outputDirectory ) {
      final File outputDir = outputDirectory.toFile();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "java",
            "--output-directory", outputDir.getAbsolutePath(), "--custom-resolver", resolverCommand(), "--enable-setters", "--setter-style",
            "FLUENT" );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();

      final File directory = Paths.get( outputDir.getAbsolutePath(), "org", "eclipse", "esmf", "test" ).toFile();
      assertThat( directory ).exists();
      assertThat( directory ).isDirectoryContaining(
            file -> "AspectWithEntity.java".equals( file.getName() ) || "TestEntity.java".equals( file.getName() ) );

      final File sourceFile = directory.toPath().resolve( "AspectWithEntity.java" ).toFile();
      assertThat( sourceFile ).content().contains( "public AspectWithEntity setTestProperty(final TestEntity testProperty)" );
   }

   @Test
   void testAspectToJavaWithFluentCompactSetters( @TempDir final Path outputDirectory ) {
      final File outputDir = outputDirectory.toFile();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "java",
            "--output-directory", outputDir.getAbsolutePath(), "--custom-resolver", resolverCommand(), "--enable-setters", "--setter-style",
            "FLUENT_COMPACT" );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();

      final File directory = Paths.get( outputDir.getAbsolutePath(), "org", "eclipse", "esmf", "test" ).toFile();
      assertThat( directory ).exists();
      assertThat( directory ).isDirectoryContaining(
            file -> "AspectWithEntity.java".equals( file.getName() ) || "TestEntity.java".equals( file.getName() ) );

      final File sourceFile = directory.toPath().resolve( "AspectWithEntity.java" ).toFile();
      assertThat( sourceFile ).content().contains( "public AspectWithEntity testProperty(final TestEntity testProperty)" );
   }

   @Test
   void testAspectToJavaStaticWithDefaultPackageName( @TempDir final Path outputDirectory ) {
      final File outputDir = outputDirectory.toFile();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "java",
            "--output-directory", outputDir.getAbsolutePath(), "--static" );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();

      final File directory = Paths.get( outputDir.getAbsolutePath(), "org", "eclipse", "esmf", "test" ).toFile();
      assertThat( directory ).exists();
      assertThat( directory ).isDirectoryContaining(
            file -> "MetaAspectWithEntity.java".equals( file.getName() ) || "MetaTestEntity.java".equals( file.getName() ) );

      final File sourceFile = directory.toPath().resolve( "MetaAspectWithEntity.java" ).toFile();
      assertThat( sourceFile ).content().contains( "package org.eclipse.esmf.test;" );
      assertThat( sourceFile ).content().contains( "class MetaAspectWithEntity implements StaticMetaClass" );
   }

   @Test
   void testAspectToJavaStaticWithCustomPackageName( @TempDir final Path outputDirectory ) {
      final File outputDir = outputDirectory.toFile();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "java",
            "--output-directory", outputDir.getAbsolutePath(), "--static", "--package-name", "com.example.foo" );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();

      final File directory = Paths.get( outputDir.getAbsolutePath(), "com", "example", "foo" ).toFile();
      assertThat( directory ).exists();
      assertThat( directory ).isDirectoryContaining(
            file -> "MetaAspectWithEntity.java".equals( file.getName() ) || "MetaTestEntity.java".equals( file.getName() ) );

      final File sourceFile = directory.toPath().resolve( "MetaAspectWithEntity.java" ).toFile();
      assertThat( sourceFile ).content().contains( "package com.example.foo;" );
      assertThat( sourceFile ).content().contains( "class MetaAspectWithEntity implements StaticMetaClass" );
   }

   @Test
   void testAspectToJavaStaticWithDefaultPackageNameWithCustomResolver( @TempDir final Path outputDirectory ) {
      final File outputDir = outputDirectory.toFile();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "java",
            "--output-directory", outputDir.getAbsolutePath(), "--static", "--custom-resolver", resolverCommand() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();

      final File directory = Paths.get( outputDir.getAbsolutePath(), "org", "eclipse", "esmf", "test" ).toFile();
      assertThat( directory ).exists();
      assertThat( directory ).isDirectoryContaining(
            file -> "MetaAspectWithEntity.java".equals( file.getName() ) || "MetaTestEntity.java".equals( file.getName() ) );

      final File sourceFile = directory.toPath().resolve( "MetaAspectWithEntity.java" ).toFile();
      assertThat( sourceFile ).content().contains( "package org.eclipse.esmf.test;" );
      assertThat( sourceFile ).content().contains( "class MetaAspectWithEntity implements StaticMetaClass" );
   }

   @Test
   void testAspectToJavaStaticWithCustomFileHeader( @TempDir final Path outputDirectory ) {
      final File outputDir = outputDirectory.toFile();
      final File templateLibraryFile = new File(
            System.getProperty( "user.dir" ) + "/../../core/esmf-aspect-model-java-generator/templates/test-macro-lib.vm" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "java",
            "--output-directory", outputDir.getAbsolutePath(), "--static", "--execute-library-macros", "--template-library-file",
            templateLibraryFile.getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();

      final File directory = Paths.get( outputDir.getAbsolutePath(), "org", "eclipse", "esmf", "test" ).toFile();
      assertThat( directory ).exists();
      assertThat( directory ).isDirectoryContaining(
            file -> "MetaAspectWithEntity.java".equals( file.getName() ) || "MetaTestEntity.java".equals( file.getName() ) );

      final File sourceFile = directory.toPath().resolve( "MetaAspectWithEntity.java" ).toFile();
      final String expectedCopyright = String.format( "Copyright (c) %s Test Inc. All rights reserved", LocalDate.now().getYear() );
      assertThat( sourceFile ).content().contains( expectedCopyright );
   }

   @Test
   void testAspectToJsonToFile( @TempDir final Path outputDirectory ) throws IOException {
      final File targetFile = outputFile( outputDirectory, "output.json" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "json", "-o",
            targetFile.getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( targetFile ).exists();
      final String output = Files.readString( targetFile.toPath() );
      assertThat( output.lines() ).hasSizeGreaterThan( 1 );
      assertThat( output ).contains( "\"entityProperty\" :" );
      final JsonNode json = new ObjectMapper().readTree( output );
      assertThat( json.isObject() ).isTrue();
      assertThat( json.get( "testProperty" ).has( "entityProperty" ) ).isTrue();
   }

   @Test
   void testAspectToJsonToStdout() throws IOException {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "json" );
      assertThat( result.stdout().lines() ).hasSizeGreaterThan( 1 );
      assertThat( result.stdout() ).contains( "\"entityProperty\" :" );
      final JsonNode json = new ObjectMapper().readTree( result.stdout() );
      assertThat( json.isObject() ).isTrue();
      assertThat( json.get( "testProperty" ).has( "entityProperty" ) ).isTrue();
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToJsonWithCount() throws IOException {
      final ExecutionResult result = sammCli.runAndExpectSuccess(
            "--disable-color", "aspect", defaultInputFile, "to", "json", "--count", "3" );
      assertThat( result.stdout() ).endsWith( "\n" );
      final List<String> records = result.stdout().lines().toList();
      assertThat( records ).hasSize( 3 );
      final ObjectMapper objectMapper = new ObjectMapper();
      for ( final String record : records ) {
         final JsonNode json = objectMapper.readTree( record );
         assertThat( json.isObject() ).isTrue();
         assertThat( json.get( "testProperty" ).has( "entityProperty" ) ).isTrue();
      }
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToJsonToStdoutIgnoringExampleValues() throws IOException {
      final String input = inputFile( TestAspect.ASPECT_WITH_SIMPLE_PROPERTIES ).getAbsolutePath();

      final ExecutionResult resultWithExampleValues = sammCli.runAndExpectSuccess(
            "--disable-color", "aspect", input, "to", "json" );
      final ExecutionResult resultIgnoringExampleValues = sammCli.runAndExpectSuccess(
            "--disable-color", "aspect", input, "to", "json", "--ignore-example-value" );

      final ObjectMapper objectMapper = new ObjectMapper();
      final JsonNode payloadWithExampleValues = objectMapper.readTree( resultWithExampleValues.stdout() );
      final JsonNode payloadIgnoringExampleValues = objectMapper.readTree( resultIgnoringExampleValues.stdout() );

      assertThat( payloadWithExampleValues.get( "testString" ).asString() ).isEqualTo( "Example Value Test" );
      assertThat( payloadIgnoringExampleValues.get( "testString" ).asString() ).isNotEqualTo( "Example Value Test" );
      assertThat( resultWithExampleValues.stderr() ).isEmpty();
      assertThat( resultIgnoringExampleValues.stderr() ).isEmpty();
   }

   @Test
   void testAspectToJsonToStdoutWithCustomResolver() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "json",
            "--custom-resolver", resolverCommand() );
      assertThat( result.stdout() ).contains( "\"entityProperty\" :" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToJsonWithDefaultTimestamp() {
      final String input = inputFile( TestAspect.ASPECT_WITH_SIMPLE_PROPERTIES ).getAbsolutePath();
      final ExecutionResult result = sammCli.runAndExpectSuccess(
            "--disable-color", "aspect", input, "to", "json" );
      assertThat( result.stdout() ).contains( "\"testLocalDateTimeWithoutExample\" : \"1970-01-01T00:00:00.000Z\"" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToJsonWithCurrentTimestamp() {
      final String input = inputFile( TestAspect.ASPECT_WITH_SIMPLE_PROPERTIES ).getAbsolutePath();
      final ExecutionResult result = sammCli.runAndExpectSuccess(
            "--disable-color", "aspect", input, "to", "json", "--current-timestamp" );
      assertThat( result.stdout() ).contains( "\"testLocalDateTimeWithoutExample\" :" );
      assertThat( result.stdout() ).doesNotContain( "\"testLocalDateTimeWithoutExample\" : \"1970-01-01T00:00:00.000Z\"" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToJsonWithRandomTimestamp() throws IOException {
      final String input = inputFile( TestAspect.ASPECT_WITH_SIMPLE_TYPES ).getAbsolutePath();
      final ExecutionResult defaultResult = sammCli.runAndExpectSuccess(
            "--disable-color", "aspect", input, "to", "json" );
      final ExecutionResult randomResult = sammCli.runAndExpectSuccess(
            "--disable-color", "aspect", input, "to", "json", "--random-timestamp" );

      final ObjectMapper objectMapper = new ObjectMapper();
      final JsonNode defaultPayload = objectMapper.readTree( defaultResult.stdout() );
      final JsonNode randomPayload = objectMapper.readTree( randomResult.stdout() );
      assertThat( randomPayload.get( "dateTimeProperty" ) ).isNotEqualTo( defaultPayload.get( "dateTimeProperty" ) );
      assertThat( randomPayload.get( "dateTimeStampProperty" ) ).isNotEqualTo( defaultPayload.get( "dateTimeStampProperty" ) );
      assertThat( defaultResult.stderr() ).isEmpty();
      assertThat( randomResult.stderr() ).isEmpty();
   }

   @Test
   void testAspectToParquetWithPayloadGenerationOptions( @TempDir final Path outputDirectory ) throws IOException {
      final File targetFile = outputFile( outputDirectory, "output.parquet" );
      final String input = inputFile( TestAspect.ASPECT_WITH_SIMPLE_PROPERTIES ).getAbsolutePath();
      final ExecutionResult result = sammCli.runAndExpectSuccess(
            "--disable-color", "aspect", input, "to", "parquet",
            "--ignore-example-value", "--current-timestamp", "--random-timestamp",
            "--compression-codec", "gzip",
            "--output", targetFile.getAbsolutePath() );

      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( targetFile ).exists().isNotEmpty();
      try ( final ParquetFileReader reader = ParquetFileReader.open( new LocalInputFile( targetFile.toPath() ) ) ) {
         assertThat( reader.getFooter().getBlocks().getFirst().getColumns().getFirst().getCodec() )
               .isEqualTo( CompressionCodecName.GZIP );
      }
   }

   @Test
   void testAspectToParquetWithCount( @TempDir final Path outputDirectory ) throws IOException {
      final File targetFile = outputFile( outputDirectory, "output.parquet" );
      final String input = inputFile( TestAspect.ASPECT_WITH_SIMPLE_PROPERTIES ).getAbsolutePath();
      final ExecutionResult result = sammCli.runAndExpectSuccess(
            "--disable-color", "aspect", input, "to", "parquet", "--count", "3",
            "--output", targetFile.getAbsolutePath() );

      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      try ( final ParquetFileReader reader = ParquetFileReader.open( new LocalInputFile( targetFile.toPath() ) ) ) {
         assertThat( reader.getRecordCount() ).isEqualTo( 3 );
      }
   }

   @Test
   void testAspectToJsonLdToFile( @TempDir final Path outputDirectory ) {
      final File targetFile = outputFile( outputDirectory, "output.json" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "jsonld", "-o",
            targetFile.getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( targetFile )
            .exists()
            .content()
            .contains( "\"@context\"" )
            .contains( "\"@graph\" : [" )
            .contains( "\"xsd\" : \"http://www.w3.org/2001/XMLSchema#\"," );
   }

   @Test
   void testAspectToJsonLdStdout() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "jsonld" );
      assertThat( result.stdout() )
            .contains( "\"@context\"" )
            .contains( "\"@graph\" : [" )
            .contains( "\"xsd\" : \"http://www.w3.org/2001/XMLSchema#\"," );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToJsonLdWithCustomResolver() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "jsonld",
            "--custom-resolver", resolverCommand() );
      assertThat( result.stdout() )
            .contains( "\"@context\"" )
            .contains( "\"@graph\" : [" )
            .contains( "\"xsd\" : \"http://www.w3.org/2001/XMLSchema#\"," );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToProtobufToFile( @TempDir final Path outputDirectory ) {
      final File targetFile = outputFile( outputDirectory, "output.proto" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "protobuf", "-o",
            targetFile.getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( targetFile ).content().startsWith( "syntax = \"proto3\";" ).contains( "package org.eclipse.esmf.test.v1_0_0;",
            "string entityProperty = 1;" );
   }

   @Test
   void testAspectToProtobufToStdout() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "protobuf" );
      assertThat( result.stdout() ).startsWith( "syntax = \"proto3\";" ).contains( "package org.eclipse.esmf.test.v1_0_0;",
            "string entityProperty = 1;" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToProtobufWithCustomResolver() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "protobuf",
            "--custom-resolver", resolverCommand() );
      assertThat( result.stdout() ).startsWith( "syntax = \"proto3\";" ).contains( "package org.eclipse.esmf.test.v1_0_0;" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToJsonSchemaToFile( @TempDir final Path outputDirectory ) {
      final File targetFile = outputFile( outputDirectory, "output.schema.json" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "schema", "-o",
            targetFile.getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( targetFile ).exists();
      assertThat( targetFile ).content().contains( "\"entityProperty\" :" );
   }

   @Test
   void testAspectToJsonSchemaToStdout() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "schema" );
      assertThat( result.stdout() ).contains( "$schema" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToJsonSchemaToFileWithCustomResolver() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "schema",
            "--custom-resolver", resolverCommand() );
      assertThat( result.stdout() ).contains( "$schema" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToOpenapiWithoutBaseUrl() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", defaultInputFile, "to", "openapi", "--json" );
      assertThat( result.exitStatus() ).isEqualTo( 2 );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).contains( "Missing required option: '--api-base-url" );
   }

   @Test
   void testAspectToOpenapiWithoutResourcePath() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "openapi", "--json",
            "--api-base-url", "https://test.example.com" );
      assertThat( result.stdout() ).contains( "\"openapi\" : \"3.0.3\"" );
      assertThat( result.stdout() ).contains( "\"url\" : \"https://test.example.com/api/v1\"" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToOpenApiWithResourcePath() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "openapi", "--json",
            "--api-base-url", "https://test.example.com", "--resource-path", "my-aspect" );
      assertThat( result.stdout() ).contains( "\"openapi\" : \"3.0.3\"" );
      assertThat( result.stdout() ).contains( "\"url\" : \"https://test.example.com/api/v1\"" );
      assertThat( result.stdout() ).contains( "\"/my-aspect\"" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToOpenApiWithResourcePathAndCustomResolver() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "openapi", "--json",
            "--api-base-url", "https://test.example.com", "--resource-path", "my-aspect", "--custom-resolver", resolverCommand() );
      assertThat( result.stdout() ).contains( "\"openapi\" : \"3.0.3\"" );
      assertThat( result.stdout() ).contains( "\"url\" : \"https://test.example.com/api/v1\"" );
      assertThat( result.stdout() ).contains( "\"/my-aspect\"" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToOpenApiWithSeparateJsonFiles( @TempDir final Path outputDirectory ) {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "openapi", "--json",
            "--api-base-url", "https://test.example.com", "--separate-files", "--output", outputDirectory.toString() );

      assertThat( outputDirectory.resolve( testModel.getName() + ".oai.json" ) ).exists();
      assertThat( outputDirectory.resolve( "TestEntity.json" ) ).exists();
      assertThat( outputDirectory.resolve( "TestEntity.json" ).toFile() ).content().contains( "This is a test entity" );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToOpenApiWithSeparateYamlFiles( @TempDir final Path outputDirectory ) {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "openapi",
            "--api-base-url", "https://test.example.com", "--separate-files", "--output", outputDirectory.toString() );

      assertThat( outputDirectory.resolve( testModel.getName() + ".oai.yaml" ) ).exists();
      assertThat( outputDirectory.resolve( "TestEntity.yaml" ) ).exists();
      assertThat( outputDirectory.resolve( "TestEntity.yaml" ).toFile() ).content().contains( "This is a test entity" );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToOpenApiWithCrudOperations() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "openapi",
            "--api-base-url", "https://test.example.com", "--include-crud" );

      assertThat( result.stdout() ).contains( "/{tenant-id}/aspect-with-entity:" );
      assertThat( result.stdout() ).contains(
            """
               post:
                     tags:
                     - AspectWithEntity
                     operationId: postAspectWithEntity
               """
      );
      assertThat( result.stdout() ).contains(
            """
               put:
                     tags:
                     - AspectWithEntity
                     operationId: putAspectWithEntity
               """
      );
      assertThat( result.stdout() ).contains(
            """
               patch:
                     tags:
                     - AspectWithEntity
                     operationId: patchAspectWithEntity
               """
      );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToOpenApiWithIncludedPostMethod() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "openapi",
            "--api-base-url", "https://test.example.com", "--include-post" );

      assertThat( result.stdout() ).contains( "/{tenant-id}/aspect-with-entity:" );
      assertThat( result.stdout() ).contains(
            """
               post:
                     tags:
                     - AspectWithEntity
                     operationId: postAspectWithEntity
               """
      );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToOpenApiWithIncludedPutMethod() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "openapi",
            "--api-base-url", "https://test.example.com", "--include-put" );

      assertThat( result.stdout() ).contains( "/{tenant-id}/aspect-with-entity:" );
      assertThat( result.stdout() ).contains(
            """
               put:
                     tags:
                     - AspectWithEntity
                     operationId: putAspectWithEntity
               """
      );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToOpenApiWithIncludedPatchMethod() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "openapi",
            "--api-base-url", "https://test.example.com", "--include-patch" );

      assertThat( result.stdout() ).contains( "/{tenant-id}/aspect-with-entity:" );
      assertThat( result.stdout() ).contains(
            """
               patch:
                     tags:
                     - AspectWithEntity
                     operationId: patchAspectWithEntity
               """
      );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToOpenApiWithIncludedPatchAndPutMethod() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "openapi",
            "--api-base-url", "https://test.example.com", "--include-patch", "--include-put" );

      assertThat( result.stdout() ).contains( "/{tenant-id}/aspect-with-entity:" );
      assertThat( result.stdout() ).contains(
            """
               patch:
                     tags:
                     - AspectWithEntity
                     operationId: patchAspectWithEntity
               """
      );
      assertThat( result.stdout() ).contains(
            """
               put:
                     tags:
                     - AspectWithEntity
                     operationId: putAspectWithEntity
               """
      );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToOpenApiWithIncludedPutAndPostMethod() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "openapi",
            "--api-base-url", "https://test.example.com", "--include-put", "--include-post" );

      assertThat( result.stdout() ).contains( "/{tenant-id}/aspect-with-entity:" );
      assertThat( result.stdout() ).contains(
            """
               post:
                     tags:
                     - AspectWithEntity
                     operationId: postAspectWithEntity
               """
      );
      assertThat( result.stdout() ).contains(
            """
               put:
                     tags:
                     - AspectWithEntity
                     operationId: putAspectWithEntity
               """
      );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToOpenApiWithQueryApi() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "openapi", "--json",
            "--api-base-url", "https://test.example.com", "--include-query-api" );
      assertThat( result.stdout() ).contains( "\"openapi\" : \"3.0.3\"" );
      assertThat( result.stdout() ).contains( "\"url\" : \"https://test.example.com/api/v1\"" );
      assertThat( result.stdout() ).contains( "\"url\" : \"https://test.example.com/query-api/v1\"" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToOpenApiWithQueryApiPath() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "openapi", "--json",
            "--api-base-url", "https://test.example.com", "--include-query-api", "--query-api-path", "/query-api/v2" );
      assertThat( result.stdout() ).contains( "\"openapi\" : \"3.0.3\"" );
      assertThat( result.stdout() ).contains( "\"url\" : \"https://test.example.com/api/v1\"" );
      assertThat( result.stdout() ).contains( "\"url\" : \"https://test.example.com/query-api/v2\"" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToOpenApiWithOperationsApiPath() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect",
            inputFile( TestAspect.ASPECT_WITH_OPERATION ).getAbsolutePath(), "to", "openapi", "--json",
            "--api-base-url", "https://test.example.com", "--operations-api-path", "/rpc-api/v2" );
      assertThat( result.stdout() ).contains( "\"openapi\" : \"3.0.3\"" );
      assertThat( result.stdout() ).contains( "\"url\" : \"https://test.example.com/api/v1\"" );
      assertThat( result.stdout() ).contains( "\"url\" : \"https://test.example.com/rpc-api/v2\"" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToAsyncapiWithoutApplicationId() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", defaultInputFile, "to", "asyncapi" );
      assertThat( result.exitStatus() ).isZero();
      assertThat( result.stdout() ).isNotEmpty();
      assertThat( result.stdout() ).contains( "asyncapi: 3.1.0" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToAsyncapiWithApplicationId() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", defaultInputFile, "to", "asyncapi", "-ai", "test:serve" );
      assertThat( result.exitStatus() ).isZero();
      assertThat( result.stdout() ).isNotEmpty();
      assertThat( result.stdout() ).contains( "asyncapi: 3.1.0" );
      assertThat( result.stdout() ).contains( "id: test:serve" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToAsyncapiWithInvalidApplicationId() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", defaultInputFile, "to", "asyncapi", "-ai", "test" );
      assertThat( result.exitStatus() ).isOne();
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).contains( "Application id must be an absolute URI." );
   }

   @Test
   void testAspectToAsyncapiWithoutChannelAddress() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", defaultInputFile, "to", "asyncapi" );
      assertThat( result.exitStatus() ).isZero();
      assertThat( result.stdout() ).isNotEmpty();
      assertThat( result.stdout() ).contains( "asyncapi: 3.1.0" );
      assertThat( result.stdout() ).contains( "address: \"/{tenant-id}/{namespace}/{version}/{aspect-name}\"" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToAsyncapiWithChannelAddress() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", defaultInputFile, "to", "asyncapi",
            "-ca", "test/address/aspect/1.0.0/TestAspect" );
      assertThat( result.exitStatus() ).isZero();
      assertThat( result.stdout() ).isNotEmpty();
      assertThat( result.stdout() ).contains( "asyncapi: 3.1.0" );
      assertThat( result.stdout() ).contains( "address: test/address/aspect/1.0.0/TestAspect" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToAsyncapiWithOutputParam( @TempDir final Path outputDirectory ) {
      final File outputAsyncApiSpecFile = outputFile( outputDirectory, testModel.getName() + ".json" );
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", defaultInputFile, "to", "asyncapi", "--json", "-ai",
            "test:serve", "-ca", "test/address/aspect/1.0.0/TestAspect", "-o", outputAsyncApiSpecFile.getAbsolutePath() );
      assertThat( result.exitStatus() ).isZero();
      assertThat( outputAsyncApiSpecFile ).exists();
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToAsyncApiWithSeparateJsonFiles( @TempDir final Path outputDirectory ) {
      final TestAspect testAspect = TestAspect.ASPECT_WITH_EVENT;
      final String inputFile = inputFile( testAspect ).getAbsolutePath();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", inputFile, "to", "asyncapi", "--json", "-ai",
            "test:serve", "-ca", "test/address/aspect/1.0.0/TestAspect", "--separate-files", "--output", outputDirectory.toString() );

      assertThat( outputDirectory.resolve( testAspect.getName() + ".aai.json" ) ).exists();
      assertThat( outputDirectory.resolve( "SomeEvent.json" ) ).exists();
      assertThat( outputDirectory.resolve( "SomeEvent.json" ).toFile() ).content().contains( "This is a test property." );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToPngWithDefaultLanguage( @TempDir final Path outputDirectory ) {
      final File targetFile = outputFile( outputDirectory, "output.png" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "png", "-o",
            targetFile.getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( targetFile ).exists();
      assertThat( contentType( targetFile ) ).isEqualTo( MediaType.image( "png" ) );
   }

   @Test
   void testAspectToPngWithGivenLanguage( @TempDir final Path outputDirectory ) {
      final File targetFile = outputFile( outputDirectory, "output.png" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "png", "-o",
            targetFile.getAbsolutePath(), "--language", "en" );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( targetFile ).exists();
      assertThat( contentType( targetFile ) ).isEqualTo( MediaType.image( "png" ) );
   }

   @Test
   void testAspectToPngWithNonExistentLanguage( @TempDir final Path outputDirectory ) {
      final File targetFile = outputFile( outputDirectory, "output.png" );
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", defaultInputFile, "to", "png", "-o",
            targetFile.getAbsolutePath(), "--language", "de" );
      assertThat( result.exitStatus() ).isEqualTo( 1 );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).contains( "The model does not contain the desired language" );
      assertThat( targetFile ).doesNotExist();
   }

   @Test
   void testAspectToPngToStdout() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "png" );
      assertThat( result.stderr() ).isEmpty();
      assertThat( contentType( result.stdoutRaw() ) ).isEqualTo( MediaType.image( "png" ) );
   }

   @Test
   void testAspectToPngWithCustomResolver() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "png",
            "--custom-resolver", resolverCommand() );
      assertThat( result.stderr() ).isEmpty();
      assertThat( contentType( result.stdoutRaw() ) ).isEqualTo( MediaType.image( "png" ) );
   }

   @Test
   void testAspectToSvgWithDefaultLanguage( @TempDir final Path outputDirectory ) {
      final File targetFile = outputFile( outputDirectory, "output.svg" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "svg", "-o",
            targetFile.getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( targetFile ).exists();
      assertThat( targetFile ).content().contains( "<svg" );
   }

   @Test
   void testAspectToSvgWithGivenLanguage( @TempDir final Path outputDirectory ) {
      final File targetFile = outputFile( outputDirectory, "output.svg" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "svg", "-o",
            targetFile.getAbsolutePath(), "--language", "en" );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( targetFile ).exists();
      assertThat( targetFile ).content().contains( "<svg" );
   }

   @Test
   void testAspectToSvgWithNonExistentLanguage( @TempDir final Path outputDirectory ) {
      final File targetFile = outputFile( outputDirectory, "output.svg" );
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", defaultInputFile, "to", "svg", "-o",
            targetFile.getAbsolutePath(), "--language", "de" );
      assertThat( result.exitStatus() ).isEqualTo( 1 );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).contains( "The model does not contain the desired language" );
      assertThat( targetFile ).doesNotExist();
   }

   @Test
   void testAspectToSvgToStdout() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "svg" );
      assertThat( result.stdout() ).contains( "<svg" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToSvgWithCustomResolver() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "svg",
            "--custom-resolver", resolverCommand() );
      assertThat( result.stdout() ).contains( "<svg" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToSvgWithDetails() {
      final File invalidModel = inputFile( InvalidTestAspect.INVALID_ENCODING );
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", invalidModel.getAbsolutePath(), "to", "svg", "--details" );
      assertThat( result.exitStatus() ).isEqualTo( 1 );
      assertThat( result.stdout() ).contains( "invalid encoding" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToSqlToStdout() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "sql" );
      assertThat( result.stdout() ).contains( "CREATE TABLE" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToSqlWithCustomColumnToStdout() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "sql",
            "--custom-column", "custom ARRAY<STRING> NOT NULL COMMENT 'Custom column'" );
      assertThat( result.stdout() ).contains( "CREATE TABLE" );
      assertThat( result.stdout() ).contains( "custom ARRAY<STRING> NOT NULL COMMENT 'Custom column'" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToSqlWithNormalizedStrategy() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "sql",
            "--mapping-strategy", "normalized" );
      // One table for each: Aspect, Entity and references table
      assertThat( StringUtils.countMatches( result.stdout(), "CREATE TABLE" ) ).isEqualTo( 3 );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToSqlWithNormalizedStrategyAndCustomColumnsPerTable() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "sql",
            "--mapping-strategy", "normalized",
            "--custom-columns-for-table", "aspect_with_entity=custom ARRAY<STRING> NOT NULL COMMENT 'Custom column'" );
      assertThat( StringUtils.countMatches( result.stdout(), "CREATE TABLE" ) ).isEqualTo( 3 );
      assertThat( result.stdout() ).contains( "custom ARRAY<STRING> NOT NULL COMMENT 'Custom column'" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToSqlWithNormalizedStrategyAndFlattenedColumns() {
      final String inputFile = inputFile( TestAspect.ASPECT_WITH_COLLECTION ).getAbsolutePath();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", inputFile, "to", "sql",
            "--mapping-strategy", "normalized", "--inline-scalar-collections" );
      assertThat( StringUtils.countMatches( result.stdout(), "CREATE TABLE" ) ).isEqualTo( 1 );
      assertThat( result.stdout() ).contains( "ARRAY<STRING>" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToPostgreSqlWithCustomColumnToStdout() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "sql",
            "--dialect", "postgresql", "--custom-column", "custom TEXT[] NOT NULL" );
      assertThat( result.stdout() ).contains( "CREATE TABLE" );
      assertThat( result.stdout() ).contains( "custom TEXT[] NOT NULL" );
      assertThat( result.stdout() ).doesNotContain( "TBLPROPERTIES" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectToSqlWithTableConstraints() {
      for ( final String dialect : List.of( "databricks", "postgresql" ) ) {
         final List<String> constraints = List.of( "PRIMARY KEY (id)", "CHECK (custom > 0)" );
         final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile,
               "to", "sql", "--dialect", dialect, "--custom-column", "custom BIGINT NOT NULL",
               "--table-constraint", constraints.get( 0 ), "--table-constraint", constraints.get( 1 ) );
         assertThat( result.stdout() ).contains( "custom BIGINT NOT NULL," );
         assertThat( result.stdout() ).contains( constraints.get( 0 ) );
         assertThat( result.stdout() ).contains( constraints.get( 1 ) );
         assertThat( result.stderr() ).isEmpty();
      }
   }

   @Test
   void testAspectToSqlWithNormalizedStrategyAndCustomConstraintsPerTable() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "to", "sql",
            "--mapping-strategy", "normalized",
            "--table-constraints-for-table", "aspect_with_entity=CHECK (_id > 0)" );
      assertThat( result.stdout() ).contains( "CHECK (_id > 0)" );
      assertThat( result.stderr() ).isEmpty();
   }

   @Test
   void testAspectEditMoveExistingFile( @TempDir final Path outputDirectory ) throws IOException {
      // Set up file system structure of writable files
      final Path modelLocation = outputDirectory.resolve( testModel.getUrn().getNamespaceMainPart() )
            .resolve( testModel.getUrn().getVersion() );
      Files.createDirectories( modelLocation );
      final File inputFile = modelLocation.resolve( "AspectWithEntity.ttl" ).toFile();
      FileUtils.copyFile( inputFile( testModel ).getAbsoluteFile(), inputFile );
      final File targetFile = modelLocation.resolve( "target.ttl" ).toFile();
      Files.createFile( targetFile.toPath() );
      try ( final PrintWriter out = new PrintWriter( targetFile ) ) {
         out.printf( "@prefix : <%s> .", testModel.getUrn().getUrnPrefix() );
      }

      // Run refactoring
      assertThat( inputFile ).content().contains( ":AspectWithEntity" );
      assertThat( targetFile ).content().doesNotContain( ":AspectWithEntity" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", inputFile.getAbsolutePath(),
            "edit", "move", "AspectWithEntity", targetFile.getName() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( inputFile ).content().doesNotContain( ":AspectWithEntity" );
      assertThat( targetFile ).content().contains( ":AspectWithEntity" );
   }

   @Test
   void testAspectEditMoveExistingFileDryRun( @TempDir final Path outputDirectory ) throws IOException {
      // Set up file system structure of writable files
      final Path modelLocation = outputDirectory.resolve( testModel.getUrn().getNamespaceMainPart() )
            .resolve( testModel.getUrn().getVersion() );
      Files.createDirectories( modelLocation );
      final File inputFile = modelLocation.resolve( "AspectWithEntity.ttl" ).toFile();
      FileUtils.copyFile( inputFile( testModel ).getAbsoluteFile(), inputFile );
      final File targetFile = modelLocation.resolve( "target.ttl" ).toFile();
      Files.createFile( targetFile.toPath() );
      try ( final PrintWriter out = new PrintWriter( targetFile ) ) {
         out.printf( "@prefix : <%s> .", testModel.getUrn().getUrnPrefix() );
      }

      // Run refactoring
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", inputFile.getAbsolutePath(),
            "edit", "move", "--dry-run", "--details", "AspectWithEntity", targetFile.getName() );
      assertThat( result.stdout() ).contains( "Changes to be performed" );
      assertThat( result.stdout() ).contains( "Remove definition of urn:samm:org.eclipse.esmf.test:1.0.0#AspectWithEntity" );
      assertThat( result.stdout() ).contains( "Add definition of urn:samm:org.eclipse.esmf.test:1.0.0#AspectWithEntity" );
      assertThat( result.stderr() ).isEmpty();
      assertThat( inputFile ).content().contains( ":AspectWithEntity" );
      assertThat( targetFile ).content().doesNotContain( ":AspectWithEntity" );
   }

   @Test
   void testAspectEditMoveNewFile( @TempDir final Path outputDirectory ) throws IOException {
      // Set up file system structure of writable files
      final Path modelLocation = outputDirectory.resolve( testModel.getUrn().getNamespaceMainPart() )
            .resolve( testModel.getUrn().getVersion() );
      Files.createDirectories( modelLocation );
      final File inputFile = modelLocation.resolve( "AspectWithEntity.ttl" ).toFile();
      FileUtils.copyFile( inputFile( testModel ).getAbsoluteFile(), inputFile );
      final File targetFile = modelLocation.resolve( "target.ttl" ).toFile();

      // Run refactoring
      assertThat( inputFile ).content().contains( ":AspectWithEntity" );
      assertThat( targetFile ).doesNotExist();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", inputFile.getAbsolutePath(),
            "edit", "move", "--copy-file-header", "AspectWithEntity", targetFile.getName() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( inputFile ).content().doesNotContain( ":AspectWithEntity" );
      assertThat( targetFile ).exists();
      assertThat( targetFile ).content().contains( ":AspectWithEntity" );
      assertThat( targetFile ).content().contains( "# Copyright" );
   }

   @Test
   void testAspectEditMoveNewFileDryRun( @TempDir final Path outputDirectory ) throws IOException {
      // Set up file system structure of writable files
      final Path modelLocation = outputDirectory.resolve( testModel.getUrn().getNamespaceMainPart() )
            .resolve( testModel.getUrn().getVersion() );
      Files.createDirectories( modelLocation );
      final File inputFile = modelLocation.resolve( "AspectWithEntity.ttl" ).toFile();
      FileUtils.copyFile( inputFile( testModel ).getAbsoluteFile(), inputFile );
      final File targetFile = modelLocation.resolve( "target.ttl" ).toFile();

      // Run refactoring
      assertThat( inputFile ).content().contains( ":AspectWithEntity" );
      assertThat( targetFile ).doesNotExist();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", inputFile.getAbsolutePath(),
            "edit", "move", "--dry-run", "--details", "AspectWithEntity", targetFile.getName() );
      assertThat( result.stdout() ).contains( "Changes to be performed" );
      assertThat( result.stdout() ).contains( "Remove definition of urn:samm:org.eclipse.esmf.test:1.0.0#AspectWithEntity" );
      assertThat( result.stdout() ).contains( "Add definition of urn:samm:org.eclipse.esmf.test:1.0.0#AspectWithEntity" );
      assertThat( result.stderr() ).isEmpty();
      assertThat( inputFile ).content().contains( ":AspectWithEntity" );
      assertThat( targetFile ).doesNotExist();
   }

   @Test
   void testAspectEditMoveOtherNamespaceExistingFile( @TempDir final Path outputDirectory ) throws IOException {
      // Set up file system structure of writable files
      final Path modelLocationNs1 = outputDirectory.resolve( testModel.getUrn().getNamespaceMainPart() )
            .resolve( testModel.getUrn().getVersion() );
      Files.createDirectories( modelLocationNs1 );
      final File inputFile = modelLocationNs1.resolve( "AspectWithEntity.ttl" ).toFile();
      FileUtils.copyFile( inputFile( testModel ).getAbsoluteFile(), inputFile );
      final String targetNamespace = "urn:samm:org.eclipse.example.newnamespace:1.0.0";
      final AspectModelUrn newNamespace = AspectModelUrn.fromUrn( targetNamespace );
      final Path modelLocationNs2 = outputDirectory.resolve( newNamespace.getNamespaceMainPart() )
            .resolve( newNamespace.getVersion() );
      Files.createDirectories( modelLocationNs2 );
      final File targetFile = modelLocationNs2.resolve( "target.ttl" ).toFile();
      Files.createFile( targetFile.toPath() );
      try ( final PrintWriter out = new PrintWriter( targetFile ) ) {
         out.printf( "@prefix : <%s#> .", targetNamespace );
      }

      // Run refactoring
      assertThat( inputFile ).content().contains( ":AspectWithEntity" );
      assertThat( targetFile ).content().doesNotContain( ":AspectWithEntity" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", inputFile.getAbsolutePath(),
            "edit", "move", "AspectWithEntity", targetFile.getName(), targetNamespace );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( inputFile ).content().doesNotContain( ":AspectWithEntity" );
      assertThat( targetFile ).content().contains( ":AspectWithEntity" );
   }

   @Test
   void testAspectEditMoveOtherNamespaceExistingFileDryRun( @TempDir final Path outputDirectory ) throws IOException {
      // Set up file system structure of writable files
      final Path modelLocationNs1 = outputDirectory.resolve( testModel.getUrn().getNamespaceMainPart() )
            .resolve( testModel.getUrn().getVersion() );
      Files.createDirectories( modelLocationNs1 );
      final File inputFile = modelLocationNs1.resolve( "AspectWithEntity.ttl" ).toFile();
      FileUtils.copyFile( inputFile( testModel ).getAbsoluteFile(), inputFile );
      final String targetNamespace = "urn:samm:org.eclipse.example.newnamespace:1.0.0";
      final AspectModelUrn newNamespace = AspectModelUrn.fromUrn( targetNamespace );
      final Path modelLocationNs2 = outputDirectory.resolve( newNamespace.getNamespaceMainPart() )
            .resolve( newNamespace.getVersion() );
      Files.createDirectories( modelLocationNs2 );
      final File targetFile = modelLocationNs2.resolve( "target.ttl" ).toFile();
      Files.createFile( targetFile.toPath() );
      try ( final PrintWriter out = new PrintWriter( targetFile ) ) {
         out.printf( "@prefix : <%s#> .", targetNamespace );
      }

      // Run refactoring
      assertThat( inputFile ).content().contains( ":AspectWithEntity" );
      assertThat( targetFile ).content().doesNotContain( ":AspectWithEntity" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", inputFile.getAbsolutePath(),
            "edit", "move", "--dry-run", "--details", "AspectWithEntity", targetFile.getName(), targetNamespace );
      assertThat( result.stdout() ).contains( "Changes to be performed" );
      assertThat( result.stdout() ).contains( "Remove definition of urn:samm:org.eclipse.esmf.test:1.0.0#AspectWithEntity" );
      assertThat( result.stdout() ).contains( "Add definition of urn:samm:org.eclipse.esmf.test:1.0.0#AspectWithEntity" );
      assertThat( result.stderr() ).isEmpty();
      assertThat( inputFile ).content().contains( ":AspectWithEntity" );
      assertThat( targetFile ).content().doesNotContain( ":AspectWithEntity" );
   }

   @Test
   void testAspectEditMoveOtherNamespaceNewFile( @TempDir final Path outputDirectory ) throws IOException {
      // Set up file system structure of writable files
      final Path modelLocationNs1 = outputDirectory.resolve( testModel.getUrn().getNamespaceMainPart() )
            .resolve( testModel.getUrn().getVersion() );
      Files.createDirectories( modelLocationNs1 );
      final File inputFile = modelLocationNs1.resolve( "AspectWithEntity.ttl" ).toFile();
      FileUtils.copyFile( inputFile( testModel ).getAbsoluteFile(), inputFile );
      final String targetNamespace = "urn:samm:org.eclipse.example.newnamespace:1.0.0";
      final AspectModelUrn newNamespace = AspectModelUrn.fromUrn( targetNamespace );
      final Path modelLocationNs2 = outputDirectory.resolve( newNamespace.getNamespaceMainPart() )
            .resolve( newNamespace.getVersion() );
      final File targetFile = modelLocationNs2.resolve( "target.ttl" ).toFile();

      // Run refactoring
      assertThat( inputFile ).content().contains( ":AspectWithEntity" );
      assertThat( targetFile ).doesNotExist();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", inputFile.getAbsolutePath(),
            "edit", "move", "--copy-file-header", "AspectWithEntity", targetFile.getName(), targetNamespace );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( inputFile ).content().doesNotContain( ":AspectWithEntity" );
      assertThat( targetFile ).exists();
      assertThat( targetFile ).content().contains( ":AspectWithEntity" );
      assertThat( targetFile ).content().contains( "# Copyright" );
   }

   @Test
   void testAspectEditMoveOtherNamespaceNewFileDryRun( @TempDir final Path outputDirectory ) throws IOException {
      // Set up file system structure of writable files
      final Path modelLocationNs1 = outputDirectory.resolve( testModel.getUrn().getNamespaceMainPart() )
            .resolve( testModel.getUrn().getVersion() );
      Files.createDirectories( modelLocationNs1 );
      final File inputFile = modelLocationNs1.resolve( "AspectWithEntity.ttl" ).toFile();
      FileUtils.copyFile( inputFile( testModel ).getAbsoluteFile(), inputFile );
      final String targetNamespace = "urn:samm:org.eclipse.example.newnamespace:1.0.0";
      final AspectModelUrn newNamespace = AspectModelUrn.fromUrn( targetNamespace );
      final Path modelLocationNs2 = outputDirectory.resolve( newNamespace.getNamespaceMainPart() )
            .resolve( newNamespace.getVersion() );
      final File targetFile = modelLocationNs2.resolve( "target.ttl" ).toFile();

      // Run refactoring
      assertThat( inputFile ).content().contains( ":AspectWithEntity" );
      assertThat( targetFile ).doesNotExist();
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", inputFile.getAbsolutePath(),
            "edit", "move", "--dry-run", "--details", "AspectWithEntity", targetFile.getName(), targetNamespace );
      assertThat( result.stdout() ).contains( "Changes to be performed" );
      assertThat( result.stdout() ).contains( "Remove definition of urn:samm:org.eclipse.esmf.test:1.0.0#AspectWithEntity" );
      assertThat( result.stdout() ).contains( "Add definition of urn:samm:org.eclipse.esmf.test:1.0.0#AspectWithEntity" );
      assertThat( result.stderr() ).isEmpty();
      assertThat( inputFile ).content().contains( ":AspectWithEntity" );
      assertThat( targetFile ).doesNotExist();
   }

   @Test
   void testAspectEditNewVersionForFile( @TempDir final Path outputDirectory ) throws IOException {
      // Set up file system structure of writable files
      final Path modelLocation = outputDirectory.resolve( testModel.getUrn().getNamespaceMainPart() )
            .resolve( testModel.getUrn().getVersion() );
      Files.createDirectories( modelLocation );
      final File inputFile = modelLocation.resolve( "AspectWithEntity.ttl" ).toFile();
      FileUtils.copyFile( inputFile( testModel ).getAbsoluteFile(), inputFile );

      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", inputFile.getAbsolutePath(),
            "edit", "newversion", "--major" );

      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      final File newlyCreatedFile = outputDirectory.resolve( testModel.getUrn().getNamespaceMainPart() )
            .resolve( "2.0.0" ).resolve( "AspectWithEntity.ttl" ).toFile();
      assertThat( newlyCreatedFile ).exists();
      assertThat( newlyCreatedFile ).content().contains( "@prefix : <urn:samm:org.eclipse.esmf.test:2.0.0#>" );
   }

   @Test
   void testAspectEditNewVersionForNamespace( @TempDir final Path outputDirectory ) throws IOException {
      // Set up file system structure of writable files
      final Path modelLocation = outputDirectory.resolve( testModel.getUrn().getNamespaceMainPart() )
            .resolve( testModel.getUrn().getVersion() );
      Files.createDirectories( modelLocation );
      final File inputFile = modelLocation.resolve( "AspectWithEntity.ttl" ).toFile();
      FileUtils.copyFile( inputFile( testModel ).getAbsoluteFile(), inputFile );

      final String namespaceUrn = TestModel.TEST_NAMESPACE.replace( "#", "" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", namespaceUrn,
            "edit", "newversion", "--major", "--models-root", outputDirectory.toFile().getAbsolutePath() );

      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      final File newlyCreatedFile = outputDirectory.resolve( testModel.getUrn().getNamespaceMainPart() )
            .resolve( "2.0.0" ).resolve( "AspectWithEntity.ttl" ).toFile();
      assertThat( newlyCreatedFile ).exists();
      assertThat( newlyCreatedFile ).content().contains( "@prefix : <urn:samm:org.eclipse.esmf.test:2.0.0#>" );
   }

   @Test
   void testAspectUsageFromFile() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "usage" );
      assertThat( result.stderr() ).isEmpty();
      assertThat( result.stdout() ).contains( TestModel.TEST_NAMESPACE + "testProperty" );
   }

   @Test
   void testAspectUsageFromUrn() {
      final String modelsRoot = inputFile( testModel ).getParentFile().getParentFile().getParentFile().getAbsolutePath();
      final String urnToCheck = TestModel.TEST_NAMESPACE + "testProperty";
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", urnToCheck, "usage",
            "--models-root", modelsRoot );
      assertThat( result.stderr() ).isEmpty();
      assertThat( result.stdout() ).contains( TestModel.TEST_NAMESPACE + "testProperty" );
   }

   @Test
   @Disabled( "Temporarily disabled due to an issue under investigation in CI" )
   void testAspectUsageWithGitHubResolution() {
      final String remoteModelsDirectory = "core/esmf-test-aspect-models/src/main/resources/valid";
      final String urnToCheck = TestModel.TEST_NAMESPACE + "testProperty";
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", urnToCheck, "usage",
            "--github", "eclipse-esmf/esmf-sdk", "--github-directory", remoteModelsDirectory );
      assertThat( result.stderr() ).isEmpty();
      assertThat( result.stdout() ).contains( TestModel.TEST_NAMESPACE + "testProperty" );
   }

   @Test
   void testAspectUsageWithCsvFormat() {
      final ExecutionResult result =
            sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "usage", "--format", "csv" );
      assertThat( result.stderr() ).isEmpty();
      // CSV output should start with header line
      assertThat( result.stdout() ).startsWith( "Element,in file,Points to,in file" );
      // Should contain some data rows in CSV format (with commas, not pipes)
      assertThat( result.stdout() ).contains( "," );
      assertThat( result.stdout() ).doesNotContain( "|" );
   }

   @Test
   void testAspectUsageWithCsvFormatShortOption() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "usage", "-f", "csv" );
      assertThat( result.stderr() ).isEmpty();
      // CSV output should start with header line
      assertThat( result.stdout() ).startsWith( "Element,in file,Points to,in file" );
      // Should contain some data rows in CSV format (with commas, not pipes)
      assertThat( result.stdout() ).contains( "," );
      assertThat( result.stdout() ).doesNotContain( "|" );
   }

   @Test
   void testAspectUsageDefaultFormatIsTable() {
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "usage" );
      assertThat( result.stderr() ).isEmpty();
      // Default table output should contain pipe characters
      assertThat( result.stdout() ).contains( "|" );
      // Should not contain commas in the header
      assertThat( result.stdout() ).doesNotStartWith( "Element,in file,Points to,in file" );
   }

   @Test
   void testAspectUsageInvalidFormat() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "aspect", defaultInputFile, "usage", "--format", "invalid" );
      assertThat( result.exitStatus() ).isEqualTo( 2 );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).contains( "Invalid value for option '--format'" );
   }

   @Test
   void testPackageWithoutSubcommand() {
      final ExecutionResult result = sammCli.apply( "--disable-color", "package" );
      assertThat( result.exitStatus() ).isEqualTo( 2 );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).contains( "Missing required parameter" );
   }

   @Test
   void testPackageImport( @TempDir final Path outputDirectory ) throws IOException {
      // Set up new empty models root directory
      final File modelsRoot = outputDirectory.toFile();
      Files.createDirectories( outputDirectory );

      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "package",
            inputFile( "namespaces.zip" ).getAbsolutePath(), "import", "--models-root", modelsRoot.getAbsolutePath() );
      assertThat( result.exitStatus() ).isEqualTo( 0 );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();

      assertThat( outputDirectory ).exists().isDirectory();
      assertThat( outputDirectory.resolve( "org.eclipse.esmf.examples" ) ).exists().isDirectory();
      assertThat( outputDirectory.resolve( "org.eclipse.esmf.examples" ).resolve( "1.0.0" ) )
            .exists().isDirectory().isNotEmptyDirectory();

      final ExecutionResult result2 = sammCli.apply( "--disable-color", "package",
            inputFile( "namespaces.zip" ).getAbsolutePath(), "import", "--models-root", modelsRoot.getAbsolutePath() );
      assertThat( result2.exitStatus() ).isEqualTo( 1 );
      assertThat( result2.stdout() ).isEmpty();
      assertThat( result2.stderr() ).contains( "already exists" );
   }

   @Test
   void testPackageExportForNamespace( @TempDir final Path outputDirectory ) throws IOException {
      // Set up models root
      final Path modelFileLocation = outputDirectory.resolve( testModel.getUrn().getNamespaceMainPart() )
            .resolve( testModel.getUrn().getVersion() );
      Files.createDirectories( modelFileLocation );
      final File targetModelFile = modelFileLocation.resolve( testModel.getName() + ".ttl" ).toFile();
      FileUtils.copyFile( new File( defaultInputFile ), targetModelFile );

      final String namespaceUrn = testModel.getUrn().getNamespaceIdentifier();
      final Path outputFile = outputDirectory.resolve( "package.zip" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "package",
            namespaceUrn, "export", "--models-root", outputDirectory.toFile().getAbsolutePath(), "--output",
            outputFile.toFile().getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( outputFile ).exists();
      assertThat( contentType( outputFile.toFile() ) ).isEqualTo( MediaType.application( "zip" ) );
      assertThat( outputFile ).isNotEmptyFile();
   }

   @Test
   void testPackageExportForAspectFromFile( @TempDir final Path outputDirectory ) {
      final Path outputFile = outputDirectory.resolve( "package.zip" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "package",
            inputFile( testModel ).getAbsolutePath(), "export", "--output", outputFile.toFile().getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( outputFile ).exists();
      assertThat( contentType( outputFile.toFile() ) ).isEqualTo( MediaType.application( "zip" ) );
   }

   @Test
   void testPackageExportForAspectFromUrn( @TempDir final Path outputDirectory ) {
      final String modelsRoot = inputFile( testModel ).getParentFile().getParentFile().getParentFile().getAbsolutePath();
      final Path outputFile = outputDirectory.resolve( "package.zip" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "package",
            testModel.getUrn().toString(), "export", "--models-root", modelsRoot, "--output", outputFile.toFile().getAbsolutePath() );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( outputFile ).exists();
      assertThat( contentType( outputFile.toFile() ) ).isEqualTo( MediaType.application( "zip" ) );
   }

   @Test
   void testImportJsonSchema( @TempDir final Path outputDirectory ) throws IOException {
      // Create test JSON schema file
      final Aspect originalAspect = TestResources.load( testModel ).aspect();
      final JsonNode jsonSchema = new AspectModelJsonSchemaGenerator( originalAspect ).getContent();
      final String schemaName = "TestAspect.schema.json";
      final File schemaFile = outputDirectory.resolve( schemaName ).toFile();
      try ( final FileOutputStream out = new FileOutputStream( schemaFile ) ) {
         new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue( out, jsonSchema );
      }

      // Import JSON schema to Aspect Model
      final AspectModelUrn targetUrn = AspectModelUrn.fromUrn( "urn:samm:org.example:1.0.0#TestAspect" );
      final ExecutionResult result = sammCli.runAndExpectSuccess( "--disable-color", "import",
            schemaFile.getAbsolutePath(), targetUrn.toString(), "--output-directory", outputDirectory.toFile().getAbsolutePath() );
      final Path outputFile = outputDirectory.resolve( targetUrn.getNamespaceMainPart() ).resolve( targetUrn.getVersion() )
            .resolve( targetUrn.getName() + ".ttl" );
      assertThat( result.stdout() ).isEmpty();
      assertThat( result.stderr() ).isEmpty();
      assertThat( outputFile ).exists().isNotEmptyFile().content().contains( ":TestAspect a samm:Aspect" );
   }

   // Test should be deleted after https://github.com/oracle/graal/issues/12782 is fixed and the
   // GraalVM version is updated.
   @Test
   void testDisableWarning( @TempDir final Path outputDirectory ) {
      final File targetFile = outputFile( outputDirectory, "output.ttl" );
      final ProcessLauncher<?> customSammCli = new MainClassProcessLauncher( SammCli.class, List.of(),
            argument -> !"-XX:ThreadPriorityPolicy=1".equals( argument ) && !argument.startsWith( "-agentlib:jdwp" ), false
      );
      final ExecutionResult result = customSammCli.runAndExpectSuccess( "--disable-color", "aspect", defaultInputFile, "prettyprint", "-o",
            targetFile.getAbsolutePath() );

      final List<Pattern> expectedPatterns = List.of(
            Pattern.compile( "WARNING: A restricted method in java\\.lang\\.System has been called" ),
            Pattern.compile( "WARNING: java\\.lang\\.System::load has been called by "
                  + "com\\.oracle\\.truffle\\.polyglot\\.JDKSupport in an unnamed module \\(file:.*\\)$" ),
            Pattern.compile( "WARNING: Use --enable-native-access=ALL-UNNAMED to avoid a warning for callers in this module" ),
            Pattern.compile( "WARNING: Restricted methods will be blocked in a future release unless native access is enabled" ),
            Pattern.compile( "WARNING: A terminally deprecated method in sun\\.misc\\.Unsafe has been called" ),
            Pattern.compile( "WARNING: sun\\.misc\\.Unsafe::objectFieldOffset has been called by "
                  + "com\\.oracle\\.truffle\\.api\\.strings\\.TStringUnsafe \\(file:.*\\)$" ),
            Pattern.compile( "WARNING: Please consider reporting this to the maintainers of class "
                  + "com\\.oracle\\.truffle\\.api\\.strings\\.TStringUnsafe" ),
            Pattern.compile( "WARNING: sun\\.misc\\.Unsafe::objectFieldOffset will be removed in a future release" )
      );

      final List<String> actualLines = Arrays.stream( result.stderr().split( "\\R" ) )
            .map( String::trim )
            .filter( s -> !s.isEmpty() )
            .toList();

      for ( final Pattern pattern : expectedPatterns ) {
         final boolean found = actualLines.stream().anyMatch( line -> pattern.matcher( line ).matches() );
         assertThat( found )
               .as( "Pattern not found: " + pattern.pattern() )
               .isTrue();
      }

      for ( final String line : actualLines ) {
         final boolean matchesAny = expectedPatterns.stream().anyMatch( pattern -> pattern.matcher( line ).matches() );
         assertThat( matchesAny )
               .as( "Unexpected line: " + line )
               .isTrue();
      }
   }
}

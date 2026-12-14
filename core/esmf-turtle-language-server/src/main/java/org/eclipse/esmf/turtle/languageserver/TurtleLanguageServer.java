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

package org.eclipse.esmf.turtle.languageserver;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.channels.AsynchronousServerSocketChannel;
import java.nio.channels.AsynchronousSocketChannel;
import java.nio.channels.Channels;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.Stream;

import org.eclipse.esmf.aspectmodel.ViolationReport;
import org.eclipse.esmf.aspectmodel.resolver.github.DocumentUriResolver;
import org.eclipse.esmf.turtle.languageserver.graphical.protocol.GraphicalViewRenderParams;
import org.eclipse.esmf.turtle.languageserver.graphical.protocol.GraphicalViewRenderResult;
import org.eclipse.esmf.turtle.languageserver.graphical.protocol.GraphicalViewResolveAttributeTargetParams;
import org.eclipse.esmf.turtle.languageserver.graphical.protocol.GraphicalViewResolveAttributeTargetResult;
import org.eclipse.esmf.turtle.languageserver.graphical.protocol.GraphicalViewResolveTargetParams;
import org.eclipse.esmf.turtle.languageserver.graphical.protocol.GraphicalViewResolveTargetResult;
import org.eclipse.esmf.turtle.languageserver.lsp.ResolutionStrategyService;
import org.eclipse.esmf.turtle.languageserver.lsp.WorkDoneProgress;
import org.eclipse.esmf.turtle.languageserver.lsp.request.ValidateDocumentParams;
import org.eclipse.esmf.turtle.languageserver.lsp.response.ValidateDocumentResponse;
import org.eclipse.esmf.turtle.languageserver.lsp.text.TurtleTextDocumentService;
import org.eclipse.esmf.turtle.languageserver.lsp.workspace.TurtleWorkspaceService;
import org.eclipse.esmf.turtle.languageserver.structure.TurtleTokenService;
import org.eclipse.esmf.turtle.languageserver.turtle.index.ExternalIndexService;
import org.eclipse.esmf.turtle.languageserver.turtle.index.RebuildIndexResult;
import org.eclipse.esmf.turtle.languageserver.turtle.index.WorkspaceIndexService;

import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.CompletionOptions;
import org.eclipse.lsp4j.DidChangeWatchedFilesCapabilities;
import org.eclipse.lsp4j.DidChangeWatchedFilesRegistrationOptions;
import org.eclipse.lsp4j.DocumentSymbolOptions;
import org.eclipse.lsp4j.FileSystemWatcher;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.InitializedParams;
import org.eclipse.lsp4j.Registration;
import org.eclipse.lsp4j.RegistrationParams;
import org.eclipse.lsp4j.SaveOptions;
import org.eclipse.lsp4j.SemanticTokensWithRegistrationOptions;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.TextDocumentSyncKind;
import org.eclipse.lsp4j.TextDocumentSyncOptions;
import org.eclipse.lsp4j.WatchKind;
import org.eclipse.lsp4j.WindowClientCapabilities;
import org.eclipse.lsp4j.WorkspaceClientCapabilities;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.jsonrpc.Launcher;
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.jsonrpc.messages.ResponseError;
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode;
import org.eclipse.lsp4j.jsonrpc.services.JsonRequest;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageClientAware;
import org.eclipse.lsp4j.services.LanguageServer;
import org.eclipse.lsp4j.services.TextDocumentService;
import org.eclipse.lsp4j.services.WorkspaceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class TurtleLanguageServer implements LanguageServer, LanguageClientAware {
   // R=18, D=4, F=6
   public static final int DEFAULT_PORT = 1846;

   private static final List<String> COMPLETION_TRIGGER_SYMBOLS = List.of( ":", "[" );
   private static final Logger LOG = LoggerFactory.getLogger( TurtleLanguageServer.class );
   private static volatile boolean serverRunning = true;
   private final ResolutionStrategyService resolutionStrategyService = new ResolutionStrategyService();
   private final WorkDoneProgress workDoneProgress = new WorkDoneProgress();
   private final WorkspaceIndexService workspaceIndexService = new WorkspaceIndexService( workDoneProgress );
   private final ExternalIndexService externalIndexService = new ExternalIndexService( resolutionStrategyService, workDoneProgress );
   private final TurtleTextDocumentService textDocumentService = new TurtleTextDocumentService( resolutionStrategyService,
         workspaceIndexService, externalIndexService, workDoneProgress );
   private final TurtleWorkspaceService workspaceService = new TurtleWorkspaceService( resolutionStrategyService, workspaceIndexService,
         externalIndexService );
   private volatile LanguageClient client;
   private volatile boolean watchedFilesRegistrationSupport;
   private volatile boolean workDoneProgressSupport;
   private volatile List<Path> workspaceFolders = List.of();

   @Override
   public CompletableFuture<InitializeResult> initialize( final InitializeParams params ) {
      textDocumentService.initialize( params );
      workspaceFolders = workspaceFolders( params );
      watchedFilesRegistrationSupport = Optional.ofNullable( params.getCapabilities() )
            .map( ClientCapabilities::getWorkspace )
            .map( WorkspaceClientCapabilities::getDidChangeWatchedFiles )
            .map( DidChangeWatchedFilesCapabilities::getDynamicRegistration )
            .orElse( false );
      workDoneProgressSupport = Optional.ofNullable( params.getCapabilities() )
            .map( ClientCapabilities::getWindow )
            .map( WindowClientCapabilities::getWorkDoneProgress )
            .orElse( false );
      final ServerCapabilities capabilities = new ServerCapabilities();
      final TextDocumentSyncOptions syncOptions = new TextDocumentSyncOptions();
      syncOptions.setOpenClose( true );
      syncOptions.setChange( TextDocumentSyncKind.Full );
      syncOptions.setSave( new SaveOptions( true ) );
      capabilities.setTextDocumentSync( syncOptions );
      capabilities.setDefinitionProvider( true );
      capabilities.setReferencesProvider( true );
      capabilities.setCompletionProvider( new CompletionOptions( false, COMPLETION_TRIGGER_SYMBOLS ) );
      capabilities.setInlineCompletionProvider( true );
      capabilities.setSemanticTokensProvider(
            new SemanticTokensWithRegistrationOptions( TurtleTokenService.SUPPORTED_TOKEN_TYPES, true, false ) );
      capabilities.setDocumentSymbolProvider( new DocumentSymbolOptions( "Turtle Document Symbols" ) );
      return CompletableFuture.completedFuture( new InitializeResult( capabilities ) );
   }

   @Override
   public void initialized( final InitializedParams params ) {
      if ( client != null && workDoneProgressSupport ) {
         workDoneProgress.enable( client );
      }
      // Indexing starts only now, the server must not send progress requests before client is initialized
      workspaceIndexService.initialize( workspaceFolders );
      externalIndexService.start();
      if ( client != null && watchedFilesRegistrationSupport ) {
         final FileSystemWatcher modelFileWatcher = new FileSystemWatcher( Either.forLeft( "**/*.ttl" ) );
         final FileSystemWatcher folderWatcher = new FileSystemWatcher( Either.forLeft( "**/*" ), WatchKind.Create + WatchKind.Delete );
         client.registerCapability( new RegistrationParams( List.of( new Registration( "turtle-watched-files",
               "workspace/didChangeWatchedFiles",
               new DidChangeWatchedFilesRegistrationOptions( List.of( modelFileWatcher, folderWatcher ) ) ) ) ) );
      }
   }

   private static List<Path> workspaceFolders( final InitializeParams params ) {
      final List<String> folderUris = params.getWorkspaceFolders() != null
            ? params.getWorkspaceFolders().stream().map( WorkspaceFolder::getUri ).toList()
            : Stream.ofNullable( params.getRootUri() ).toList();
      return folderUris.stream()
            .flatMap( uri -> DocumentUriResolver.localFilePath( URI.create( uri ) ).stream() )
            .toList();
   }

   @Override
   public CompletableFuture<Object> shutdown() {
      textDocumentService.shutdown();
      workspaceIndexService.close();
      externalIndexService.close();
      return CompletableFuture.completedFuture( null );
   }

   @Override
   public void exit() {
      System.exit( 0 );
   }

   @Override
   public TextDocumentService getTextDocumentService() {
      return textDocumentService;
   }

   @Override
   public WorkspaceService getWorkspaceService() {
      return workspaceService;
   }

   @Override
   public void connect( final LanguageClient client ) {
      this.client = client;
      textDocumentService.connect( client );
   }

   @Deprecated
   @JsonRequest( "turtle/aspectValidation/validateDocument" )
   public CompletableFuture<ViolationReport> validateDocument( final ValidateDocumentParams params ) {
      if ( params == null || params.uri() == null ) {
         return CompletableFuture.completedFuture( ViolationReport.EMPTY );
      }
      return textDocumentService.validateDocument( params.uri() );
   }

   @JsonRequest( "turtle/aspectValidation/validateDocumentV2" )
   public CompletableFuture<String> validateDocumentV2( final ValidateDocumentParams params ) {
      if ( params == null || params.uri() == null || params.uri().isEmpty() ) {
         throw new ResponseErrorException(
               new ResponseError( ResponseErrorCode.InvalidParams, "Missing or invalid parameters", params ) );
      }
      return textDocumentService.validateDocument( params.uri() )
            .thenApply( report -> report.isEmpty() ? ValidateDocumentResponse.SUCCESS : ValidateDocumentResponse.FAILURE )
            .thenApply( ValidateDocumentResponse::wireValue );
   }

   @JsonRequest( "turtle/index/rebuild" )
   public CompletableFuture<RebuildIndexResult> rebuildIndex() {
      final CompletableFuture<Integer> workspaceFiles = workspaceIndexService.rebuild();
      final CompletableFuture<Integer> externalFiles = externalIndexService.requestRebuild();
      return workspaceFiles.thenCombine( externalFiles, RebuildIndexResult::new );
   }

   @JsonRequest( "turtle/graphicalView/render" )
   public CompletableFuture<GraphicalViewRenderResult> renderGraphicalView( final GraphicalViewRenderParams params ) {
      return textDocumentService.renderGraphicalView( params );
   }

   @JsonRequest( "turtle/graphicalView/resolveTarget" )
   public CompletableFuture<GraphicalViewResolveTargetResult> resolveGraphicalViewTarget( final GraphicalViewResolveTargetParams params ) {
      return textDocumentService.resolveGraphicalViewTarget( params );
   }

   @JsonRequest( "turtle/graphicalView/resolveAttributeTarget" )
   public CompletableFuture<GraphicalViewResolveAttributeTargetResult> resolveGraphicalViewAttributeTarget(
         final GraphicalViewResolveAttributeTargetParams params ) {
      return textDocumentService.resolveGraphicalViewAttributeTarget( params );
   }

   /**
    * Starts the language server using stdin/stdout communication.
    * This method does not return.
    */
   @SuppressWarnings( "UseOfSystemOutOrSystemErr" )
   public static void launchForStdio() {
      final TurtleLanguageServer server = new TurtleLanguageServer();
      try {
         final Launcher<LanguageClient> launcher = Launcher.createLauncher( server, LanguageClient.class, System.in, System.out );
         server.connect( launcher.getRemoteProxy() );
         launcher.startListening().get();
      } catch ( final InterruptedException exception ) {
         Thread.currentThread().interrupt();
         LOG.error( "[server] listener interrupted", exception );
      } catch ( final Exception exception ) {
         LOG.error( "[server] terminated with error", exception );
      }
   }

   /**
    * Starts the language server using socket communication.
    * This method does not return.
    *
    * @param port the port to listen on
    */
   public static void launchForSocket( final int port ) {
      try ( final AsynchronousServerSocketChannel serverSocket = AsynchronousServerSocketChannel.open() ) {
         serverSocket.bind( new InetSocketAddress( "localhost", port ) );
         LOG.info( "[server] starting port={}", port );

         while ( serverRunning ) {
            LOG.info( "[server] waiting for client connection port={}", port );
            final AsynchronousSocketChannel socketChannel = serverSocket.accept().get();
            LOG.info( "[server] client connected" );

            // Handle each connection in a separate thread so we can immediately accept new connections
            final Thread clientThread = new Thread( () -> handleClientConnection( socketChannel ) );
            clientThread.setName( "LSP-Client-Handler-" + System.currentTimeMillis() );
            clientThread.setDaemon( true );
            clientThread.start();
         }
      } catch ( final IOException exception ) {
         LOG.error( "[server] failed to launch", exception );
      } catch ( final InterruptedException exception ) {
         Thread.currentThread().interrupt();
         serverRunning = false;
         LOG.error( "[server] listener interrupted", exception );
      } catch ( final ExecutionException exception ) {
         LOG.error( "[server] failed to accept client connection", exception );
      }
   }

   private static void handleClientConnection( final AsynchronousSocketChannel socketChannel ) {
      handleClientConnection( socketChannel, new TurtleLanguageServer() );
   }

   static void handleClientConnection( final AsynchronousSocketChannel socketChannel,
         final TurtleLanguageServer languageServer ) {
      try ( final var inputStream = Channels.newInputStream( socketChannel );
            final var outputStream = Channels.newOutputStream( socketChannel );
            final var executorService = Executors.newCachedThreadPool();
            socketChannel ) {
         final Launcher<LanguageClient> launcher =
               Launcher.createIoLauncher( languageServer, LanguageClient.class, inputStream,
                     outputStream, executorService, Function.identity() );
         languageServer.connect( launcher.getRemoteProxy() );
         launcher.startListening().get();
         LOG.info( "[server] client disconnected" );
      } catch ( final InterruptedException exception ) {
         Thread.currentThread().interrupt();
         LOG.error( "[server] client connection handler interrupted", exception );
      } catch ( final Exception exception ) {
         LOG.error( "[server] failed to handle client connection", exception );
      } finally {
         languageServer.shutdown();
      }
   }
}

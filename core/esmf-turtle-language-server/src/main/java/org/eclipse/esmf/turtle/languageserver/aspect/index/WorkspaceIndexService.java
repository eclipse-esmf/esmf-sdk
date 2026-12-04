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

package org.eclipse.esmf.turtle.languageserver.aspect.index;

import java.io.IOException;
import java.net.URI;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.eclipse.esmf.turtle.languageserver.common.uri.DocumentUriResolver;
import org.eclipse.esmf.turtle.languageserver.lsp.text.ParsedDocument;

import com.google.common.collect.Streams;
import org.eclipse.lsp4j.FileChangeType;
import org.eclipse.lsp4j.FileEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Maintains the {@link ModelIndex} of the model files in the workspace folders. Open documents are indexed with their
 * current (possibly unsaved) content, all other files with their content on disk.
 */
public class WorkspaceIndexService implements AutoCloseable {
   private static final Logger LOG = LoggerFactory.getLogger( WorkspaceIndexService.class );
   private static final Set<String> EXCLUDED_DIRECTORIES = Set.of( "target", "node_modules" );

   private final ModelIndex index = new ModelIndex();
   private final ModelFileIndexer indexer;
   private final Set<URI> openDocuments = Collections.synchronizedSet( new HashSet<>() );
   private final ExecutorService executor = Executors.newSingleThreadExecutor( runnable -> {
      final Thread thread = new Thread( runnable, "workspace-index-worker" );
      thread.setDaemon( true );
      return thread;
   } );
   private final Function<String, ModelIndexCache> caches;
   private final IndexProgress progress;
   private volatile List<Path> workspaceFolders = List.of();
   private volatile ModelIndexCache cache;

   public WorkspaceIndexService() {
      this( new IndexProgress() );
   }

   public WorkspaceIndexService( final IndexProgress progress ) {
      this( ModelIndexCache::new, progress, new ModelFileIndexer() );
   }

   WorkspaceIndexService( final Function<String, ModelIndexCache> caches ) {
      this( caches, new IndexProgress(), new ModelFileIndexer() );
   }

   WorkspaceIndexService( final Function<String, ModelIndexCache> caches, final IndexProgress progress, final ModelFileIndexer indexer ) {
      this.caches = caches;
      this.progress = progress;
      this.indexer = indexer;
   }

   public ModelIndex index() {
      return index;
   }

   public void initialize( final List<Path> workspaceFolders ) {
      this.workspaceFolders = List.copyOf( workspaceFolders );
      if ( workspaceFolders.isEmpty() ) {
         return;
      }
      cache = caches.apply( "workspace-" + ModelFileIndex.contentHash( workspaceFolders.toString() ).substring( 0, 16 ) );
      executor.execute( () -> scan( false ) );
   }

   public CompletableFuture<Integer> rebuild() {
      if ( cache == null ) {
         return CompletableFuture.completedFuture( index.files().size() );
      }
      return CompletableFuture.supplyAsync( () -> scan( true ), executor );
   }

   public void update( final ParsedDocument parsedDocument ) {
      final ModelFileIndex fileIndex = indexer.index( parsedDocument );
      synchronized ( openDocuments ) {
         openDocuments.add( fileIndex.uri() );
         index.put( fileIndex );
      }
   }

   public void didClose( final URI uri ) {
      final URI normalizedUri = DocumentUriResolver.normalize( uri );
      openDocuments.remove( normalizedUri );
      executor.execute( () -> refresh( normalizedUri ) );
   }

   public void didChangeWatchedFiles( final List<FileEvent> changes ) {
      executor.execute( () -> changes.forEach( change -> {
         final URI uri = DocumentUriResolver.normalize( URI.create( change.getUri() ) );
         if ( openDocuments.contains( uri ) ) {
            return;
         }
         final Optional<Path> path = DocumentUriResolver.localFilePath( uri );
         if ( change.getType() == FileChangeType.Deleted ) {
            path.filter( this::isInWorkspace ).ifPresentOrElse( this::removeBelow, () -> removeIfClosed( uri ) );
         } else if ( path.filter( Files::isDirectory ).isPresent() ) {
            path.filter( directory -> isInWorkspace( directory ) && !isExcludedDirectory( directory ) )
                  .ifPresent( directory -> indexDirectory( directory ) );
         } else {
            refresh( uri );
         }
      } ) );
   }

   private void removeBelow( final Path deleted ) {
      index.files().stream()
            .map( ModelFileIndex::uri )
            .filter( uri -> DocumentUriResolver.localFilePath( uri ).filter( file -> file.startsWith( deleted ) ).isPresent() )
            .forEach( this::removeIfClosed );
   }

   private void removeIfClosed( final URI uri ) {
      synchronized ( openDocuments ) {
         if ( !openDocuments.contains( uri ) ) {
            index.remove( uri );
         }
      }
   }

   private void indexDirectory( final Path directory ) {
      try {
         walkModelFiles( directory, file -> refresh( DocumentUriResolver.normalize( file.toUri() ) ) );
      } catch ( final IOException exception ) {
         LOG.debug( "[workspace-index] could not scan folder {}: {}", directory, exception.getMessage() );
      }
   }

   private int scan( final boolean rebuild ) {
      final IndexProgress.Task task = progress.begin( "Indexing workspace Models" );
      int indexedCount = 0;
      try {
         if ( rebuild ) {
            cache.clear();
         }
         indexedCount = scanWorkspaceFolders();
      } finally {
         task.end( "Indexed " + indexedCount + " workspace Model files" );
      }
      return indexedCount;
   }

   private int scanWorkspaceFolders() {
      final Map<URI, ModelFileIndex> cachedFiles = cache.load().stream()
            .collect( Collectors.toMap( ModelFileIndex::uri, Function.identity(), ( first, second ) -> first ) );
      final Set<URI> workspaceFiles = new HashSet<>();
      for ( final Path folder : workspaceFolders ) {
         try {
            walkModelFiles( folder, file -> {
               final URI uri = DocumentUriResolver.normalize( file.toUri() );
               workspaceFiles.add( uri );
               if ( !openDocuments.contains( uri ) ) {
                  indexFile( file, cachedFiles.get( uri ) );
               }
            } );
         } catch ( final IOException exception ) {
            LOG.warn( "[workspace-index] could not scan workspace folder {}: {}", folder, exception.getMessage() );
         }
      }
      if ( Thread.currentThread().isInterrupted() ) {
         return workspaceFiles.size();
      }
      synchronized ( openDocuments ) {
         workspaceFiles.addAll( openDocuments );
         index.retain( workspaceFiles );
      }
      cache.store( index.files() );
      LOG.debug( "[workspace-index] indexed {} files", workspaceFiles.size() );
      return workspaceFiles.size();
   }

   private void refresh( final URI uri ) {
      if ( openDocuments.contains( uri ) ) {
         return;
      }
      DocumentUriResolver.localFilePath( uri )
            .filter( file -> isModelFile( file ) && isInWorkspace( file ) )
            .ifPresentOrElse( file -> indexFile( file, index.get( uri ).orElse( null ) ), () -> removeIfClosed( uri ) );
   }

   private void walkModelFiles( final Path start, final Consumer<Path> action ) throws IOException {
      Files.walkFileTree( start, new SimpleFileVisitor<>() {
         @Override
         public FileVisitResult preVisitDirectory( final Path directory, final BasicFileAttributes attributes ) {
            return !directory.equals( start ) && isExcludedDirectory( directory )
                  ? FileVisitResult.SKIP_SUBTREE
                  : FileVisitResult.CONTINUE;
         }

         @Override
         public FileVisitResult visitFile( final Path file, final BasicFileAttributes attributes ) {
            if ( Thread.currentThread().isInterrupted() ) {
               return FileVisitResult.TERMINATE;
            }
            if ( isModelFile( file ) ) {
               action.accept( file );
            }
            return FileVisitResult.CONTINUE;
         }
      } );
   }

   private boolean isInWorkspace( final Path path ) {
      final Path parent = path.getParent();
      return parent != null && workspaceFolders.stream()
            .filter( parent::startsWith )
            .anyMatch( folder -> Streams.stream( folder.relativize( parent ) ).noneMatch( WorkspaceIndexService::isExcludedDirectory ) );
   }

   private static boolean isExcludedDirectory( final Path directory ) {
      final String name = Optional.ofNullable( directory.getFileName() ).map( Path::toString ).orElse( "" );
      return name.startsWith( "." ) || EXCLUDED_DIRECTORIES.contains( name );
   }

   private void indexFile( final Path file, final ModelFileIndex existing ) {
      try {
         final String content = Files.readString( file );
         final ModelFileIndex fileIndex = existing != null && existing.contentHash().equals( ModelFileIndex.contentHash( content ) )
               ? existing
               : indexer.index( file.toUri(), content );
         synchronized ( openDocuments ) {
            if ( !openDocuments.contains( fileIndex.uri() ) ) {
               index.put( fileIndex );
            }
         }
      } catch ( final IOException | RuntimeException exception ) {
         LOG.debug( "[workspace-index] could not index {}: {}", file, exception.getMessage() );
         removeIfClosed( file.toUri() );
      }
   }

   private boolean isModelFile( final Path file ) {
      return file.getFileName() != null && file.getFileName().toString().endsWith( ".ttl" ) && Files.isRegularFile( file );
   }

   @Override
   public void close() {
      executor.shutdown();
      try {
         if ( !executor.awaitTermination( 1, TimeUnit.SECONDS ) ) {
            executor.shutdownNow();
         }
         // A file that is currently being indexed can not be interrupted; its daemon worker must keep the indexer
         if ( executor.awaitTermination( 1, TimeUnit.SECONDS ) ) {
            indexer.close();
         }
      } catch ( final InterruptedException exception ) {
         Thread.currentThread().interrupt();
      }
      if ( cache != null ) {
         cache.store( index.files() );
      }
   }
}

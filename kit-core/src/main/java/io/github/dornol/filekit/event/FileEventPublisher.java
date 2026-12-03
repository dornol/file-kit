package io.github.dornol.filekit.event;

import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.spi.FileEventListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.function.Consumer;

/**
 * Publishes file lifecycle events to registered {@link FileEventListener}s.
 *
 * <p>Listener exceptions are logged and swallowed (fire-and-forget) so that
 * a failing listener never breaks the file operation itself.</p>
 */
public class FileEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(FileEventPublisher.class);

    private final List<FileEventListener> listeners;

    /**
     * Creates a publisher for the given listeners.
     *
     * @param listeners list of listeners to notify; empty list = no-op
     */
    public FileEventPublisher(List<FileEventListener> listeners) {
        this.listeners = List.copyOf(listeners);
    }

    /**
     * Notifies listeners of {@link FileEventListener#onUploaded}.
     *
     * @param metadata the saved metadata
     */
    public void fireUploaded(FileMetadata metadata) {
        dispatch("onUploaded", listener -> listener.onUploaded(metadata));
    }

    /**
     * Notifies listeners of {@link FileEventListener#onDownloaded}.
     *
     * @param metadata the downloaded file's metadata
     */
    public void fireDownloaded(FileMetadata metadata) {
        dispatch("onDownloaded", listener -> listener.onDownloaded(metadata));
    }

    /**
     * Notifies listeners of {@link FileEventListener#onDeleted}.
     *
     * @param metadata the deleted file's metadata
     */
    public void fireDeleted(FileMetadata metadata) {
        dispatch("onDeleted", listener -> listener.onDeleted(metadata));
    }

    /**
     * Notifies listeners of {@link FileEventListener#onCopied}.
     *
     * @param source the original file
     * @param copy   the new copy
     */
    public void fireCopied(FileMetadata source, FileMetadata copy) {
        dispatch("onCopied", listener -> listener.onCopied(source, copy));
    }

    /**
     * Notifies listeners of {@link FileEventListener#onMoved}.
     *
     * @param source the file before the move
     * @param moved  the file after the move
     */
    public void fireMoved(FileMetadata source, FileMetadata moved) {
        dispatch("onMoved", listener -> listener.onMoved(source, moved));
    }

    /**
     * Notifies listeners of {@link FileEventListener#onRenamed}.
     *
     * @param before the metadata before the rename
     * @param after  the metadata after the rename
     */
    public void fireRenamed(FileMetadata before, FileMetadata after) {
        dispatch("onRenamed", listener -> listener.onRenamed(before, after));
    }

    /**
     * Notifies listeners of {@link FileEventListener#onUploadFailed}.
     *
     * @param metadata the metadata that would have been saved
     * @param cause    why the upload failed
     */
    public void fireUploadFailed(FileMetadata metadata, Throwable cause) {
        dispatch("onUploadFailed", listener -> listener.onUploadFailed(metadata, cause));
    }

    /**
     * Notifies listeners of {@link FileEventListener#onDownloadFailed}.
     *
     * @param metadata metadata of the file that could not be delivered
     * @param cause    why delivery failed
     * @since 0.2.4
     */
    public void fireDownloadFailed(FileMetadata metadata, Throwable cause) {
        dispatch("onDownloadFailed", listener -> listener.onDownloadFailed(metadata, cause));
    }

    private void dispatch(String eventName, Consumer<FileEventListener> action) {
        for (FileEventListener listener : listeners) {
            try {
                action.accept(listener);
            } catch (Exception e) {
                log.warn("FileEventListener.{} failed: {}", eventName, e.getMessage(), e);
            }
        }
    }
}

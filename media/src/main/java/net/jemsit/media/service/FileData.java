package net.jemsit.media.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * An uploaded file waiting to be processed: a temp file on disk, not its bytes on the heap. Uploads
 * are processed a few at a time while the rest wait, and holding every waiting photo in memory could
 * use up the heap; on disk they only cost space. Whoever finishes with one calls {@link #delete()}.
 */
public record FileData(Path path, String originalFileName) {

    public void delete() {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // a temp file left behind is cleaned up with the container; nothing to tell the user
        }
    }
}

package net.jemsit.media.service;

import java.nio.file.Path;

public interface ImageProcessingService {

    /**
     * Watermarks and converts {@code input} to WebP. Returns a new temp file that the caller deletes;
     * {@code input} is left in place.
     */
    Path processImageWithWaterMark(Path input, String filename) throws Exception;
}

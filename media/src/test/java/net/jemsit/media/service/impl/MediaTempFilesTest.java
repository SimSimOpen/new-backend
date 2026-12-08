package net.jemsit.media.service.impl;

import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import net.jemsit.common.api.ProductApi;
import net.jemsit.media.service.FileData;
import net.jemsit.media.service.ImageProcessingService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ApplicationEventPublisher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MediaTempFilesTest {

    @TempDir
    Path dir;

    @Test
    void listingUploadDeletesTheUploadedAndTheProcessedFiles() throws Exception {
        ImageProcessingService processing = mock(ImageProcessingService.class);
        List<Path> processedFiles = new ArrayList<>();
        when(processing.processImageWithWaterMark(any(Path.class), anyString())).thenAnswer(inv -> {
            Path out = Files.createTempFile(dir, "processed-", ".webp");
            Files.write(out, new byte[]{1, 2, 3});
            processedFiles.add(out);
            return out;
        });
        MinioClient minio = mock(MinioClient.class);
        ProductApi productApi = mock(ProductApi.class);
        AsyncMediaServiceImpl service = new AsyncMediaServiceImpl(
                minio, productApi, processing, mock(ApplicationEventPublisher.class), new Semaphore(3));

        List<FileData> files = List.of(upload("a.jpg"), upload("b.png"), upload("c.heic"));
        service.asyncCarMediaUpload(5L, files, 9L);

        verify(minio, times(3)).putObject(any(PutObjectArgs.class));
        verify(productApi).addCarImage(any(), any());
        files.forEach(f -> assertThat(f.path()).doesNotExist());
        processedFiles.forEach(p -> assertThat(p).doesNotExist());
    }

    @Test
    void uploadedFilesAreDeletedEvenWhenProcessingFails() throws Exception {
        ImageProcessingService processing = mock(ImageProcessingService.class);
        when(processing.processImageWithWaterMark(any(Path.class), anyString())).thenThrow(new IllegalStateException("ffmpeg"));
        AsyncMediaServiceImpl service = new AsyncMediaServiceImpl(mock(MinioClient.class), mock(ProductApi.class),
                processing, mock(ApplicationEventPublisher.class), new Semaphore(3));

        List<FileData> files = List.of(upload("a.jpg"), upload("b.jpg"));
        service.asyncServiceMediaUpload(1L, files, 2L);

        files.forEach(f -> assertThat(f.path()).doesNotExist());
    }

    @Test
    void extensionIsKeptOnlyWhenItIsPlain() {
        assertThat(ImageProcessingServiceImpl.extensionOf("photo.JPG")).isEqualTo(".JPG");
        assertThat(ImageProcessingServiceImpl.extensionOf("img.heic")).isEqualTo(".heic");
        assertThat(ImageProcessingServiceImpl.extensionOf("noext")).isEqualTo(".jpg");
        assertThat(ImageProcessingServiceImpl.extensionOf(null)).isEqualTo(".jpg");
        assertThat(ImageProcessingServiceImpl.extensionOf("x.j/../../etc")).isEqualTo(".jpg");
    }

    /** The real ffmpeg pipeline, from a file on disk to a WebP file on disk, when ffmpeg is installed. */
    @Test
    void ffmpegWatermarksAFileFromDisk() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isExecutable(Path.of("/usr/bin/ffmpeg")), "ffmpeg not installed");
        Path input = Files.createTempFile(dir, "upload-", ".png");
        Process make = new ProcessBuilder("ffmpeg", "-f", "lavfi", "-i", "color=c=blue:s=640x480", "-frames:v", "1", "-y",
                input.toString()).redirectErrorStream(true).start();
        make.getInputStream().readAllBytes();
        assertThat(make.waitFor()).isZero();

        ImageProcessingServiceImpl processing = new ImageProcessingServiceImpl();
        processing.init();
        try {
            Path out = processing.processImageWithWaterMark(input, "photo.png");
            try {
                assertThat(Files.size(out)).isPositive();
                assertThat(input).exists();
            } finally {
                Files.deleteIfExists(out);
            }
        } finally {
            processing.cleanup();
        }
    }

    private FileData upload(String name) throws Exception {
        Path path = Files.createTempFile(dir, "upload-", ImageProcessingServiceImpl.extensionOf(name));
        Files.write(path, new byte[]{9, 9, 9});
        return new FileData(path, name);
    }
}

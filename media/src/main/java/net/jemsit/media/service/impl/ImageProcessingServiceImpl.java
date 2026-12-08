package net.jemsit.media.service.impl;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import net.jemsit.common.exceptions.UserException;
import net.jemsit.media.service.ImageProcessingService;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

@Service
@Slf4j
public class ImageProcessingServiceImpl implements ImageProcessingService {

    private Path logoTempPath;

    @PostConstruct
    public void init() throws Exception {
        ClassPathResource logo = new ClassPathResource("SimSim-Logo.png");
        logoTempPath = Files.createTempFile("simsim-logo-", ".png");
        Files.copy(logo.getInputStream(), logoTempPath, StandardCopyOption.REPLACE_EXISTING);
        log.info("Logo extracted to: {}", logoTempPath);
    }

    @PreDestroy
    public void cleanup() throws Exception {
        Files.deleteIfExists(logoTempPath);
    }

    @Override
    public Path processImageWithWaterMark(Path inputPath, String filename) throws Exception {
        Path outputPath = Files.createTempFile("processed-", ".webp");
        boolean done = false;
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    "ffmpeg",
                    "-i", inputPath.toString(),
                    "-i", logoTempPath.toString(),
                    "-filter_complex",
                    "[1:v]scale=150:-1[logo];" +
                            "[0:v]scale=1920:-1,eq=brightness=0.05:contrast=1.1:saturation=1.2[img];" +
                            "[img][logo]overlay=W-w-20:H-h-20",
                    "-quality", "82",
                    "-y",
                    outputPath.toString()
            );
            pb.redirectErrorStream(true);
            Process process = pb.start();

            String output = new String(process.getInputStream().readAllBytes());
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                log.error("ffmpeg failed with exit code {}: {}", exitCode, output);
                throw new UserException("Image processing failed: " + output);
            }
            done = true;
            return outputPath;
        } finally {
            if (!done) {
                Files.deleteIfExists(outputPath);
            }
        }
    }

    /** The upload's extension, which tells ffmpeg the input format; ".jpg" when there is none. */
    public static String extensionOf(String filename) {
        if (filename == null) return ".jpg";
        int dot = filename.lastIndexOf('.');
        String ext = dot >= 0 ? filename.substring(dot) : "";
        // Only a plain extension may reach a file name.
        return ext.matches("\\.[A-Za-z0-9]{1,8}") ? ext : ".jpg";
    }

}

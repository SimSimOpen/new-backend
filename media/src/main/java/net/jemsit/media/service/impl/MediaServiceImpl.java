package net.jemsit.media.service.impl;

import io.minio.MinioClient;
import io.minio.RemoveObjectArgs;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.jemsit.common.UserContext;
import net.jemsit.common.api.ProductApi;
import net.jemsit.common.exceptions.UserException;
import net.jemsit.media.service.AsyncMediaService;
import net.jemsit.media.service.FileData;
import net.jemsit.media.service.MediaService;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Objects;

@RequiredArgsConstructor
@Service
@Slf4j
public class MediaServiceImpl implements MediaService {

    private final MinioClient minioClient;
    private final ProductApi productApi;
    private final AsyncMediaService asyncMediaService;

    @Override
    public Long uploadMedia(Long propertyId, List<MultipartFile> files) {
        Long userId = UserContext.getUserId();
        if (propertyId == null) {
            propertyId = productApi.createPropertyDraft(userId).id();
        }
        asyncMediaService.asyncProductMediaUpload(propertyId, readFiles(files), userId);
        return propertyId;
    }

    @Override
    public Long uploadCarMedia(Long carId, List<MultipartFile> files) {
        Long userId = UserContext.getUserId();
        if (carId == null) {
            carId = productApi.createCarDraft(userId).id();
        } else {
            // Checked here, on the request thread: the async upload has no user context.
            productApi.requireCarEditable(carId);
        }
        asyncMediaService.asyncCarMediaUpload(carId, readFiles(files), userId);
        return carId;
    }

    @Override
    public Long uploadSecondHandMedia(Long itemId, List<MultipartFile> files) {
        Long userId = UserContext.getUserId();
        if (itemId == null) {
            itemId = productApi.createSecondHandDraft(userId).id();
        } else {
            // Checked here, on the request thread: the async upload has no user context.
            productApi.requireSecondHandEditable(itemId);
        }
        asyncMediaService.asyncSecondHandMediaUpload(itemId, readFiles(files), userId);
        return itemId;
    }

    @Override
    public Long uploadServiceMedia(Long listingId, List<MultipartFile> files) {
        Long userId = UserContext.getUserId();
        if (listingId == null) {
            listingId = productApi.createServiceDraft(userId).id();
        } else {
            // Checked here, on the request thread: the async upload has no user context.
            productApi.requireServiceEditable(listingId);
        }
        asyncMediaService.asyncServiceMediaUpload(listingId, readFiles(files), userId);
        return listingId;
    }

    // Copied here, on the request thread: the multipart temp files are gone by the time the async
    // upload runs. Copied to disk rather than read into memory, so photos waiting for their turn in
    // ffmpeg do not sit on the heap (a burst of uploads could otherwise exhaust it).
    private static List<FileData> readFiles(List<MultipartFile> files) {
        return files.stream()
                .map(MediaServiceImpl::toTempFile)
                .filter(Objects::nonNull)
                .toList();
    }

    private static FileData toTempFile(MultipartFile file) {
        Path path = null;
        try {
            path = Files.createTempFile("upload-", ImageProcessingServiceImpl.extensionOf(file.getOriginalFilename()));
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, path, StandardCopyOption.REPLACE_EXISTING);
            }
            return new FileData(path, file.getOriginalFilename());
        } catch (Exception e) {
            log.error("Error saving uploaded file {}: {}", file.getOriginalFilename(), e.getMessage());
            if (path != null) {
                new FileData(path, null).delete();
            }
            return null;
        }
    }

    @Override
    public void deleteMedia(String mediaUrl) {
        var parts = mediaUrl.split("/");
        String bucket = parts[1];
        String object = mediaUrl.substring(bucket.length() + 1);
        try {
            minioClient.removeObject(
                    RemoveObjectArgs.builder()
                            .bucket(bucket)
                            .object(object)
                            .build()
            );
        } catch (Exception e) {
            log.error("Error deleting file from MinIO: {}", e.getMessage());
            throw new UserException("Failed to delete image. Please try again.");
        }
    }

    @Override
    public Long uploadUserAvatar(Long userId, MultipartFile file) {
        FileData data = toTempFile(file);
        if (data == null) {
            throw new UserException("Failed to upload avatar. Please try again.");
        }
        asyncMediaService.asyncUserAvatarUpload(userId, data);
        return userId;
    }
}

package com.ebs.biocrop.service;

import com.ebs.biocrop.entity.ProductImage;
import com.ebs.biocrop.entity.enums.ImageResolution;
import com.ebs.biocrop.exception.AppException;
import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.HttpMethod;
import com.google.cloud.storage.Storage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.net.URL;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Service
public class GcsImageStorageService {

    private final Storage storage;
    private final String bucketName;

    /**
     * Signed URLs are valid for 7 days, but on Cloud Run every storage.signUrl() call is a remote
     * IAM signBlob request (~15-25 ms each). Listing hundreds of products x 3 image variants made
     * catalog endpoints take ~45 s. Cache each object's signed URL for 12 hours (well inside the
     * 7-day validity) so repeat list calls sign nothing.
     */
    private static final long SIGNED_URL_CACHE_TTL_MS = TimeUnit.HOURS.toMillis(12);
    private static final long SIGNING_COOLDOWN_MS = TimeUnit.MINUTES.toMillis(1);
    private static final int SIGNED_URL_CACHE_MAX = 50_000;
    private record CachedSignedUrl(String url, long expiresAtMs) { }
    private final ConcurrentHashMap<String, CachedSignedUrl> signedUrlCache = new ConcurrentHashMap<>();
    private volatile long signingDisabledUntilMs = 0L;

    private String signCached(String objectName) {
        long now = System.currentTimeMillis();
        CachedSignedUrl cached = signedUrlCache.get(objectName);
        if (cached != null && cached.expiresAtMs() > now) {
            return cached.url();
        }
        String fallbackUrl = "https://storage.googleapis.com/" + bucketName + "/" + objectName;
        if (signingDisabledUntilMs > now) {
            return fallbackUrl;
        }
        String resolvedUrl;
        try {
            resolvedUrl = storage.signUrl(BlobInfo.newBuilder(bucketName, objectName).build(), 7, TimeUnit.DAYS,
                    Storage.SignUrlOption.withV4Signature()).toString();
        } catch (Exception ex) {
            // Short cooldown on transient IAM signBlob errors; never poison the 12h cache with an unsigned URL
            signingDisabledUntilMs = now + SIGNING_COOLDOWN_MS;
            return fallbackUrl;
        }
        if (signedUrlCache.size() >= SIGNED_URL_CACHE_MAX) {
            signedUrlCache.entrySet().removeIf(e -> e.getValue().expiresAtMs() <= now);
            if (signedUrlCache.size() >= SIGNED_URL_CACHE_MAX) signedUrlCache.clear();
        }
        signedUrlCache.put(objectName, new CachedSignedUrl(resolvedUrl, now + SIGNED_URL_CACHE_TTL_MS));
        return resolvedUrl;
    }

    public GcsImageStorageService(
            Storage storage,
            @Value("${app.gcs.bucket-name}") String bucketName) {
        this.storage = storage;
        this.bucketName = bucketName;
    }

    public String uploadVariant(
            String sellerId,
            String productId,
            String imageId,
            ImageResolution resolution,
            String extension,
            String contentType,
            byte[] imageBytes) {

        requireSafeSegment(sellerId, "Seller ID");
        requireSafeSegment(productId, "Product ID");
        requireSafeSegment(imageId, "Image ID");

        if (resolution == null) {
            throw badRequest("Image resolution is required");
        }
        if (imageBytes == null || imageBytes.length == 0) {
            throw badRequest("Image data is empty");
        }

        String normalizedExtension =
                extension == null ? "" : extension.toLowerCase(Locale.ROOT);

        boolean validFormat =
                ("jpg".equals(normalizedExtension) && "image/jpeg".equals(contentType))
                        || ("png".equals(normalizedExtension) && "image/png".equals(contentType));

        if (!validFormat) {
            throw badRequest("Only JPEG and PNG image variants are supported");
        }

        String objectName = "Sellers/" + sellerId
                + "/products/" + productId
                + "/" + resolution.folder()
                + "/" + imageId + "." + normalizedExtension;

        BlobInfo blobInfo = BlobInfo.newBuilder(bucketName, objectName)
                .setContentType(contentType)
                .build();

        storage.create(
                blobInfo,
                imageBytes,
                Storage.BlobTargetOption.doesNotExist());

        return objectName;
    }

    public String uploadCategoryImage(String categoryId, byte[] imageBytes, String extension, String contentType) {
        requireSafeSegment(categoryId, "Category ID");
        if (imageBytes == null || imageBytes.length == 0) {
            throw badRequest("Image data is empty");
        }
        String normalizedExtension = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        boolean validFormat = ("jpg".equals(normalizedExtension) && "image/jpeg".equals(contentType))
                || ("png".equals(normalizedExtension) && "image/png".equals(contentType));
        if (!validFormat) {
            throw badRequest("Only JPEG and PNG category images are supported");
        }
        String objectName = "Categories/" + categoryId + "/images/" + UUID.randomUUID() + "." + normalizedExtension;
        BlobInfo blobInfo = BlobInfo.newBuilder(bucketName, objectName).setContentType(contentType).build();
        storage.create(blobInfo, imageBytes, Storage.BlobTargetOption.doesNotExist());
        return "gs://" + bucketName + "/" + objectName;
    }

    public String createCategoryImageReadUrl(String categoryId, String storageUri) {
        requireSafeSegment(categoryId, "Category ID");
        String objectName = categoryImageObjectName(categoryId, storageUri);
        return signCached(objectName);
    }

    public void deleteCategoryImage(String categoryId, String storageUri) {
        requireSafeSegment(categoryId, "Category ID");
        if (storageUri == null) return;
        storage.delete(bucketName, categoryImageObjectName(categoryId, storageUri));
    }

    public String uploadBannerImage(String bannerId, byte[] imageBytes, String extension, String contentType) {
        return uploadBannerMedia(bannerId, imageBytes, extension, contentType, false);
    }

    public String uploadBannerMedia(String bannerId, byte[] mediaBytes, String extension, String contentType, boolean isVideo) {
        requireSafeSegment(bannerId, "Banner ID");
        if (mediaBytes == null || mediaBytes.length == 0) {
            throw badRequest(isVideo ? "Video data is empty" : "Image data is empty");
        }
        String normalizedExtension = extension == null ? (isVideo ? "mp4" : "jpeg") : extension.toLowerCase(Locale.ROOT);
        String folder = isVideo ? "videos" : "images";
        String objectName = "Banners/" + bannerId + "/" + folder + "/" + UUID.randomUUID() + "." + normalizedExtension;
        try {
            BlobInfo blobInfo = BlobInfo.newBuilder(bucketName, objectName).setContentType(contentType).build();
            storage.create(blobInfo, mediaBytes, Storage.BlobTargetOption.doesNotExist());
            return "gs://" + bucketName + "/" + objectName;
        } catch (Exception ex) {
            if (isVideo) {
                throw new IllegalStateException("Failed to upload banner video to storage: " + ex.getMessage(), ex);
            }
            return "data:" + contentType + ";base64," + java.util.Base64.getEncoder().encodeToString(mediaBytes);
        }
    }

    public Map<String, String> createBannerMediaUploadUrl(String bannerId, String extension, String contentType, boolean isVideo) {
        requireSafeSegment(bannerId, "Banner ID");
        String normalizedExtension = extension == null ? (isVideo ? "mp4" : "jpeg") : extension.toLowerCase(Locale.ROOT);
        String folder = isVideo ? "videos" : "images";
        String objectName = "Banners/" + bannerId + "/" + folder + "/" + UUID.randomUUID() + "." + normalizedExtension;
        BlobInfo blobInfo = BlobInfo.newBuilder(bucketName, objectName)
                .setContentType(contentType)
                .build();
        URL signedUrl = storage.signUrl(
                blobInfo,
                15,
                TimeUnit.MINUTES,
                Storage.SignUrlOption.httpMethod(HttpMethod.PUT),
                Storage.SignUrlOption.withContentType(),
                Storage.SignUrlOption.withV4Signature());
        return Map.of(
                "uploadUrl", signedUrl.toString(),
                "storageUri", "gs://" + bucketName + "/" + objectName,
                "contentType", contentType,
                "mediaType", isVideo ? "VIDEO" : "IMAGE"
        );
    }

    public boolean isBannerObjectOwned(String bannerId, String storageUri) {
        if (storageUri == null || storageUri.isBlank()) return false;
        requireSafeSegment(bannerId, "Banner ID");
        String prefix = "gs://" + bucketName + "/Banners/" + bannerId + "/";
        return storageUri.startsWith(prefix);
    }

    public String createBannerImageReadUrl(String bannerId, String storageUri) {
        if (storageUri == null || storageUri.isBlank()) return null;
        if (storageUri.startsWith("http://") || storageUri.startsWith("https://") || storageUri.startsWith("data:")) {
            return storageUri;
        }
        requireSafeSegment(bannerId, "Banner ID");
        String prefix = "gs://" + bucketName + "/";
        String objectName = storageUri.startsWith(prefix) ? storageUri.substring(prefix.length()) : storageUri;
        return signCached(objectName);
    }

    public void deleteBannerImage(String bannerId, String storageUri) {
        if (storageUri == null || storageUri.isBlank() || storageUri.startsWith("data:")) return;
        requireSafeSegment(bannerId, "Banner ID");
        String prefix = "gs://" + bucketName + "/";
        String objectName = storageUri.startsWith(prefix) ? storageUri.substring(prefix.length()) : storageUri;
        try {
            storage.delete(bucketName, objectName);
        } catch (Exception ignored) {
        }
    }

    public String uploadCollectionImage(String collectionId, byte[] imageBytes, String extension, String contentType) {
        requireSafeSegment(collectionId, "Collection ID");
        if (imageBytes == null || imageBytes.length == 0) {
            throw badRequest("Image data is empty");
        }
        String normalizedExtension = extension == null ? "jpeg" : extension.toLowerCase(Locale.ROOT);
        String objectName = "Collections/" + collectionId + "/images/" + UUID.randomUUID() + "." + normalizedExtension;
        try {
            BlobInfo blobInfo = BlobInfo.newBuilder(bucketName, objectName).setContentType(contentType).build();
            storage.create(blobInfo, imageBytes, Storage.BlobTargetOption.doesNotExist());
            return "gs://" + bucketName + "/" + objectName;
        } catch (Exception ex) {
            return "data:" + contentType + ";base64," + java.util.Base64.getEncoder().encodeToString(imageBytes);
        }
    }

    public String uploadSubCollectionImage(String collectionId, String subCollectionId, byte[] imageBytes, String extension, String contentType) {
        requireSafeSegment(collectionId, "Collection ID");
        requireSafeSegment(subCollectionId, "SubCollection ID");
        if (imageBytes == null || imageBytes.length == 0) {
            throw badRequest("Image data is empty");
        }
        String normalizedExtension = extension == null ? "jpeg" : extension.toLowerCase(Locale.ROOT);
        String objectName = "Collections/" + collectionId + "/subcollections/" + subCollectionId + "/images/" + UUID.randomUUID() + "." + normalizedExtension;
        try {
            BlobInfo blobInfo = BlobInfo.newBuilder(bucketName, objectName).setContentType(contentType).build();
            storage.create(blobInfo, imageBytes, Storage.BlobTargetOption.doesNotExist());
            return "gs://" + bucketName + "/" + objectName;
        } catch (Exception ex) {
            return "data:" + contentType + ";base64," + java.util.Base64.getEncoder().encodeToString(imageBytes);
        }
    }

    public String uploadGeneralCollectionImage(byte[] imageBytes, String extension, String contentType) {
        if (imageBytes == null || imageBytes.length == 0) {
            throw badRequest("Image data is empty");
        }
        String normalizedExtension = extension == null ? "jpeg" : extension.toLowerCase(Locale.ROOT);
        String objectName = "Collections/uploads/" + UUID.randomUUID() + "." + normalizedExtension;
        try {
            BlobInfo blobInfo = BlobInfo.newBuilder(bucketName, objectName).setContentType(contentType).build();
            storage.create(blobInfo, imageBytes, Storage.BlobTargetOption.doesNotExist());
            return createCollectionImageReadUrl("uploads", "gs://" + bucketName + "/" + objectName);
        } catch (Exception ex) {
            return "data:" + contentType + ";base64," + java.util.Base64.getEncoder().encodeToString(imageBytes);
        }
    }

    public String uploadSellerLogo(byte[] imageBytes, String extension, String contentType) {
        if (imageBytes == null || imageBytes.length == 0) {
            throw badRequest("Logo image data is empty");
        }
        String normalizedExtension = extension == null ? "png" : extension.toLowerCase(Locale.ROOT);
        String objectName = "Sellers/logos/" + UUID.randomUUID() + "." + normalizedExtension;
        try {
            BlobInfo blobInfo = BlobInfo.newBuilder(bucketName, objectName).setContentType(contentType).build();
            storage.create(blobInfo, imageBytes, Storage.BlobTargetOption.doesNotExist());
            return "https://storage.googleapis.com/" + bucketName + "/" + objectName;
        } catch (Exception ex) {
            return "data:" + contentType + ";base64," + java.util.Base64.getEncoder().encodeToString(imageBytes);
        }
    }

    public String createCollectionImageReadUrl(String collectionId, String storageUri) {
        if (storageUri == null || storageUri.isBlank()) return null;
        if (storageUri.startsWith("data:") || storageUri.startsWith("http://") || storageUri.startsWith("https://")) {
            return storageUri;
        }
        requireSafeSegment(collectionId, "Collection ID");
        String objectName = collectionImageObjectName(collectionId, storageUri);
        return signCached(objectName);
    }

    public void deleteCollectionImage(String storageUri) {
        if (storageUri == null || storageUri.isBlank() || storageUri.startsWith("data:")) return;
        String objectName = storageUri;
        String expectedGsPrefix = "gs://" + bucketName + "/";
        if (storageUri.startsWith("gs://")) {
            if (storageUri.startsWith(expectedGsPrefix)) {
                objectName = storageUri.substring(expectedGsPrefix.length());
            } else {
                return;
            }
        }
        try {
            storage.delete(bucketName, objectName);
        } catch (Exception ignored) { }
    }

    private String collectionImageObjectName(String collectionId, String storageUri) {
        if (storageUri == null) {
            throw badRequest("Collection image storage URI is required");
        }
        String objectName = storageUri;
        String expectedGsPrefix = "gs://" + bucketName + "/";
        if (storageUri.startsWith("gs://")) {
            if (!storageUri.startsWith(expectedGsPrefix)) {
                throw badRequest("Collection image belongs to a different storage bucket");
            }
            objectName = storageUri.substring(expectedGsPrefix.length());
        }
        return objectName;
    }

    private String categoryImageObjectName(String categoryId, String storageUri) {
        if (storageUri == null) {
            throw badRequest("Category image storage URI is required");
        }
        String objectName = storageUri;
        String expectedGsPrefix = "gs://" + bucketName + "/";
        if (storageUri.startsWith("gs://")) {
            if (!storageUri.startsWith(expectedGsPrefix)) {
                throw badRequest("Category image belongs to a different storage bucket");
            }
            objectName = storageUri.substring(expectedGsPrefix.length());
        }
        String categoryPrefix = "Categories/" + categoryId + "/";
        boolean validCategoryImagePath = objectName.startsWith(categoryPrefix + "images/")
                || objectName.startsWith(categoryPrefix + "icons/");
        if (!validCategoryImagePath) {
            throw badRequest("Image object does not belong to this category");
        }
        return objectName;
    }

    public ProductImage uploadImage(
            String sellerId,
            String productId,
            ProductImageVariantService.Variants variants,
            int displayOrder) {

        String imageId = UUID.randomUUID().toString();
        List<String> uploadedObjectNames = new ArrayList<>();

        try {
            String original = uploadVariant(
                    sellerId, productId, imageId, ImageResolution.ORIGINAL,
                    variants.extension(), variants.contentType(), variants.originalBytes());
            uploadedObjectNames.add(original);

            String mid = uploadVariant(
                    sellerId, productId, imageId, ImageResolution.MID,
                    variants.extension(), variants.contentType(), variants.midBytes());
            uploadedObjectNames.add(mid);

            String low = uploadVariant(
                    sellerId, productId, imageId, ImageResolution.LOW,
                    variants.extension(), variants.contentType(), variants.lowBytes());
            uploadedObjectNames.add(low);

            ProductImage image = new ProductImage();
            image.setId(imageId);
            image.setOriginalObjectName(original);
            image.setMidObjectName(mid);
            image.setLowObjectName(low);
            image.setDisplayOrder(displayOrder);
            return image;
        } catch (RuntimeException uploadFailure) {
            for (String objectName : uploadedObjectNames) {
                try {
                    storage.delete(bucketName, objectName);
                } catch (RuntimeException cleanupFailure) {
                    uploadFailure.addSuppressed(cleanupFailure);
                }
            }
            throw uploadFailure;
        }
    }


    public void deleteImageVariants(
            String sellerId,
            String productId,
            ProductImage image) {

        String effectiveSellerId = (sellerId == null || sellerId.isBlank())
                ? "platform"
                : sellerId.trim();
        requireSafeSegment(effectiveSellerId, "Seller ID");
        requireSafeSegment(productId, "Product ID");

        if (image == null) {
            return;
        }

        for (String objectName : new String[] {
                image.getOriginalObjectName(),
                image.getMidObjectName(),
                image.getLowObjectName()}) {

            if (objectName != null && belongsToProduct(productId, objectName)) {
                storage.delete(bucketName, objectName);
            }
        }
    }

    public String createReadUrl(
            String sellerId,
            String productId,
            String objectName) {

        String effectiveSellerId = (sellerId == null || sellerId.isBlank())
                ? "platform"
                : sellerId.trim();
        requireSafeSegment(effectiveSellerId, "Seller ID");
        requireSafeSegment(productId, "Product ID");

        if (!belongsToProduct(productId, objectName)) {
            throw badRequest("Image object does not belong to this product");
        }

        return signCached(objectName);
    }

    /**
     * Image object names are stable asset identifiers. A product may be reassigned to another seller
     * without moving its existing GCS objects, so validate the product folder rather than the
     * current seller folder. This still prevents one product from signing or deleting another
     * product's objects.
     */
    static boolean belongsToProduct(String productId, String objectName) {
        if (objectName == null) {
            return false;
        }

        String[] segments = objectName.split("/", 6);
        return segments.length == 6
                && "Sellers".equals(segments[0])
                && segments[1].matches("[A-Za-z0-9_-]{1,128}")
                && "products".equals(segments[2])
                && productId.equals(segments[3])
                && List.of("original", "mid", "low").contains(segments[4])
                && !segments[5].isBlank();
    }

    private void requireSafeSegment(String value, String label) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{1,128}")) {
            throw badRequest(label + " is invalid");
        }
    }

    private AppException badRequest(String message) {
        return new AppException(message, HttpStatus.BAD_REQUEST);
    }
}

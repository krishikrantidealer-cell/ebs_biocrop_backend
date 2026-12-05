package com.ebs.biocrop.service;

import java.util.List;
import java.util.Map;

public interface MerchandisingService {
    Map<String, Object> getPublicManifest();
    List<Map<String, Object>> listSurfaces();
    Map<String, Object> getSurfaceDetail(String surfaceKey, String mode);
    Map<String, Object> saveDraft(String surfaceKey, Map<String, Object> request, String actorId, String actorName);
    Map<String, Object> publish(String surfaceKey, Map<String, Object> request, String actorId, String actorName);
    Map<String, Object> discardDraft(String surfaceKey, String actorId);
    Map<String, Object> updateVisibility(String surfaceKey, Boolean sectionEnabled, Integer sectionOrder, String actorId);
    List<Map<String, Object>> listSnapshots(String surfaceKey);
    Map<String, Object> revertToSnapshot(String surfaceKey, long targetVersion, boolean publishNow, String actorId, String actorName);
    Map<String, Object> bulkPlace(Map<String, Object> request, String actorId, String actorName);
    List<Map<String, Object>> getProductPlacements(String productId);
}

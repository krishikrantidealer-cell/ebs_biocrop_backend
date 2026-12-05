package com.ebs.biocrop;

import com.ebs.biocrop.entity.MerchandisingSnapshot;
import com.ebs.biocrop.entity.MerchandisingSurface;
import com.ebs.biocrop.entity.Product;
import com.ebs.biocrop.entity.User;
import com.ebs.biocrop.entity.enums.UserRole;
import com.ebs.biocrop.exception.AppException;
import com.ebs.biocrop.repository.CategoryRepository;
import com.ebs.biocrop.repository.MerchandisingSnapshotRepository;
import com.ebs.biocrop.repository.MerchandisingSurfaceRepository;
import com.ebs.biocrop.repository.ProductCollectionRepository;
import com.ebs.biocrop.repository.UserRepository;
import com.ebs.biocrop.service.RedisJsonCache;
import com.ebs.biocrop.service.impl.MerchandisingServiceImpl;
import com.ebs.biocrop.websocket.WebSocketService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MerchandisingServiceTest {

    @Mock private MerchandisingSurfaceRepository surfaceRepository;
    @Mock private MerchandisingSnapshotRepository snapshotRepository;
    @Mock private CategoryRepository categoryRepository;
    @Mock private ProductCollectionRepository collectionRepository;
    @Mock private UserRepository userRepository;
    @Mock private MongoTemplate mongoTemplate;
    @Mock private RedisJsonCache redisCache;
    @Mock private WebSocketService webSocketService;

    private MerchandisingServiceImpl service;
    private final Map<String, MerchandisingSurface> store = new HashMap<>();
    private final List<MerchandisingSnapshot> snapshots = new ArrayList<>();

    @BeforeEach
    void setUp() {
        store.clear();
        snapshots.clear();
        service = new MerchandisingServiceImpl(
                surfaceRepository, snapshotRepository, categoryRepository, collectionRepository, mongoTemplate);
        ReflectionTestUtils.setField(service, "redisCache", redisCache);
        ReflectionTestUtils.setField(service, "webSocketService", webSocketService);
        ReflectionTestUtils.setField(service, "userRepository", userRepository);

        lenient().when(surfaceRepository.findBySurfaceKey(any())).thenAnswer(inv -> Optional.ofNullable(store.get(inv.getArgument(0))));
        lenient().when(surfaceRepository.findAll()).thenAnswer(inv -> new ArrayList<>(store.values()));
        lenient().when(surfaceRepository.save(any(MerchandisingSurface.class))).thenAnswer(inv -> {
            MerchandisingSurface s = inv.getArgument(0);
            if (s.getId() == null) s.setId("surf-" + store.size());
            s.setVersion((s.getVersion() == null ? 0L : s.getVersion()) + 1L);
            store.put(s.getSurfaceKey(), s);
            return s;
        });
        lenient().when(snapshotRepository.save(any(MerchandisingSnapshot.class))).thenAnswer(inv -> {
            MerchandisingSnapshot snap = inv.getArgument(0);
            snap.setId("snap-" + snapshots.size());
            snapshots.add(snap);
            return snap;
        });
        lenient().when(snapshotRepository.findBySurfaceKeyOrderByPublishedVersionDesc(any())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            return snapshots.stream()
                    .filter(s -> key.equals(s.getSurfaceKey()))
                    .sorted((a, b) -> Long.compare(b.getPublishedVersion(), a.getPublishedVersion()))
                    .toList();
        });
        lenient().when(snapshotRepository.findBySurfaceKeyAndPublishedVersion(any(), any())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            Long ver = inv.getArgument(1);
            return snapshots.stream()
                    .filter(s -> key.equals(s.getSurfaceKey()) && ver.equals(s.getPublishedVersion()))
                    .findFirst();
        });
        lenient().when(mongoTemplate.find(any(Query.class), eq(Product.class))).thenAnswer(inv -> {
            Product p1 = new Product(); p1.setId("p1"); p1.setTitle("Prod 1"); p1.setSku("SKU1");
            Product p2 = new Product(); p2.setId("p2"); p2.setTitle("Prod 2"); p2.setSku("SKU2");
            Product p3 = new Product(); p3.setId("p3"); p3.setTitle("Prod 3"); p3.setSku("SKU3");
            return List.of(p1, p2, p3);
        });
    }

    @Test
    @DisplayName("Independent ordering across surfaces, deduplication, and pinned-first sorting")
    void testIndependentOrderingAndPinning() {
        // Surface A: p2 pinned, duplicate p1 ignored
        service.publish("collection:best", Map.of(
                "placements", List.of(
                        Map.of("productId", "p1", "pinned", false, "visible", true),
                        Map.of("productId", "p2", "pinned", true, "visible", true),
                        Map.of("productId", "p1", "pinned", false, "visible", true)
                )
        ), "admin1", "Admin");

        // Surface B: p3 first, p1 second (completely independent of Surface A)
        service.publish("category:insecticides", Map.of(
                "placements", List.of(
                        Map.of("productId", "p3", "pinned", false, "visible", true),
                        Map.of("productId", "p1", "pinned", false, "visible", true)
                )
        ), "admin1", "Admin");

        Map<String, Object> manifest = service.getPublicManifest();
        @SuppressWarnings("unchecked")
        Map<String, Object> surfaces = (Map<String, Object>) manifest.get("surfaces");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bestItems = (List<Map<String, Object>>) ((Map<String, Object>) surfaces.get("collection:best")).get("items");
        assertEquals(2, bestItems.size());
        assertEquals("p2", bestItems.get(0).get("productId")); // pinned moved to #1
        assertEquals("p1", bestItems.get(1).get("productId"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> catItems = (List<Map<String, Object>>) ((Map<String, Object>) surfaces.get("category:insecticides")).get("items");
        assertEquals(2, catItems.size());
        assertEquals("p3", catItems.get(0).get("productId"));
        assertEquals("p1", catItems.get(1).get("productId"));

        verify(redisCache, times(2)).invalidateRegion(MerchandisingServiceImpl.CACHE_REGION);
        verify(webSocketService, times(2)).broadcast(eq("merchandising:published"), any());
    }

    @Test
    @DisplayName("Optimistic concurrency throws 409 Conflict on stale expectedVersion")
    void testOptimisticConcurrencyConflict() {
        service.saveDraft("global:default", Map.of(
                "placements", List.of(Map.of("productId", "p1"))
        ), "admin1", "Admin 1");

        AppException ex = assertThrows(AppException.class, () ->
                service.saveDraft("global:default", Map.of(
                        "expectedVersion", 999L,
                        "placements", List.of(Map.of("productId", "p2"))
                ), "admin2", "Admin 2"));

        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        verify(webSocketService).sendToRole(eq("ROLE_ADMIN"), eq("merchandising:draft_updated"), any());
    }

    @Test
    @DisplayName("Public manifest excludes hidden and out-of-schedule placements, and revert restores prior version")
    void testVisibilityScheduleAndRevert() {
        Instant past = Instant.now().minusSeconds(3600);
        Instant future = Instant.now().plusSeconds(3600);

        service.publish("collection:seasonal", Map.of(
                "placements", List.of(
                        Map.of("productId", "p1", "visible", true),
                        Map.of("productId", "p2", "visible", false),
                        Map.of("productId", "p3", "visible", true, "startAt", future.toString(), "endAt", future.plusSeconds(7200).toString())
                )
        ), "admin1", "Admin");

        Map<String, Object> manifest = service.getPublicManifest();
        @SuppressWarnings("unchecked")
        Map<String, Object> surfaces = (Map<String, Object>) manifest.get("surfaces");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) ((Map<String, Object>) surfaces.get("collection:seasonal")).get("items");
        assertEquals(1, items.size());
        assertEquals("p1", items.get(0).get("productId"));

        // Publish v2 with only p2
        service.publish("collection:seasonal", Map.of(
                "placements", List.of(Map.of("productId", "p2", "visible", true))
        ), "admin1", "Admin");

        // Revert to v1 and publish immediately
        service.revertToSnapshot("collection:seasonal", 1L, true, "admin1", "Admin");
        MerchandisingSurface afterRevert = store.get("collection:seasonal");
        assertEquals(3L, afterRevert.getPublishedVersion());
        assertEquals("p1", afterRevert.getPublishedPlacements().get(0).getProductId());
        assertTrue(past.isBefore(Instant.now()));
    }

    @Test
    @DisplayName("home:brands surface discovers active partner brands, preserves custom order, and publishes to manifest")
    void testHomeBrandsMerchandising() {
        User u1 = new User(); u1.setId("s1"); u1.setShopName("Essential bio crop science"); u1.setShopImage("https://cdn/ebs.png"); u1.setSellerCode("S001");
        User u2 = new User(); u2.setId("s2"); u2.setShopName("Bayer CropScience Ltd"); u2.setShopImage("https://cdn/bayer.png"); u2.setSellerCode("S002");
        User u3 = new User(); u3.setId("s3"); u3.setShopName("Syngenta India Ltd"); u3.setShopImage("https://cdn/syngenta.png"); u3.setSellerCode("S003");
        when(userRepository.findActiveByRole(UserRole.ROLE_SELLER)).thenReturn(List.of(u1, u2, u3));

        // Discovery includes home:brands under Homepage Sections
        List<Map<String, Object>> discovered = service.listSurfaces();
        assertTrue(discovered.stream().anyMatch(s ->
                "home:brands".equals(s.get("surfaceKey")) && "Homepage Sections".equals(s.get("groupLabel"))));

        // Initial seeded detail contains all 3 partner brands with logos
        Map<String, Object> seeded = service.getSurfaceDetail("home:brands", "draft");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> seededItems = (List<Map<String, Object>>) seeded.get("placements");
        assertEquals(3, seededItems.size());

        // Publish custom order: syngenta pinned #1, bayer #2, ebs #3
        service.publish("home:brands", Map.of(
                "placements", List.of(
                        Map.of("productId", "bayer", "pinned", false, "visible", true),
                        Map.of("productId", "syngenta", "pinned", true, "visible", true),
                        Map.of("productId", "ebs-essential-bio-crop-science", "pinned", false, "visible", true)
                )
        ), "admin1", "Admin");

        Map<String, Object> manifest = service.getPublicManifest();
        @SuppressWarnings("unchecked")
        Map<String, Object> surfaces = (Map<String, Object>) manifest.get("surfaces");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> brandItems = (List<Map<String, Object>>) ((Map<String, Object>) surfaces.get("home:brands")).get("items");
        assertEquals(3, brandItems.size());
        assertEquals("syngenta", brandItems.get(0).get("productId"));
        assertEquals("bayer", brandItems.get(1).get("productId"));
        assertEquals("ebs-essential-bio-crop-science", brandItems.get(2).get("productId"));
    }
}

package com.ebs.biocrop;

import com.ebs.biocrop.entity.Order;
import com.ebs.biocrop.entity.OrderItem;
import com.ebs.biocrop.entity.Product;
import com.ebs.biocrop.entity.ProductDimensions;
import com.ebs.biocrop.entity.ProductVariant;
import com.ebs.biocrop.repository.ProductRepository;
import com.ebs.biocrop.service.impl.ShiprocketServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ShiprocketDimensionsTest {

    @Mock private Environment environment;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ProductRepository productRepository;

    private ShiprocketServiceImpl shiprocketService;

    @BeforeEach
    void setUp() {
        shiprocketService = new ShiprocketServiceImpl(environment, new ObjectMapper(), redisTemplate);
        ReflectionTestUtils.setField(shiprocketService, "productRepository", productRepository);
    }

    @Test
    @DisplayName("Snapshot copies cm, mm, and inch dimensions and resolves exact single-item package")
    void testSnapshotAndSingleItemResolution() {
        ProductVariant variant = new ProductVariant();
        variant.setId("v1");
        variant.setSwg(1250.0);
        variant.setDimensions(List.of(new ProductDimensions(240.0, 120.0, 80.0, "mm")));

        OrderItem item = new OrderItem();
        item.setProductId("p1");
        item.setVariantId("v1");
        item.setQuantity(1);
        OrderItem.VariantSnapshot vs = new OrderItem.VariantSnapshot();
        vs.setSwg(BigDecimal.valueOf(1250));
        OrderItem.VariantSnapshot.applyPackageFromVariant(vs, variant);
        item.setVariantSnapshot(vs);

        Order order = new Order();
        order.setItems(List.of(item));

        Order.Shipment pkg = shiprocketService.resolvePackage(order, order.getItems());
        assertEquals(24.0, pkg.getLengthCm());
        assertEquals(12.0, pkg.getBreadthCm());
        assertEquals(8.0, pkg.getHeightCm());
        assertEquals(1.25, pkg.getPackageWeightKg());
    }

    @Test
    @DisplayName("Multi-unit and multi-item orders aggregate weight and stack height")
    void testMultiItemAggregation() {
        OrderItem itemA = new OrderItem();
        itemA.setQuantity(2);
        OrderItem.VariantSnapshot vsA = new OrderItem.VariantSnapshot();
        vsA.setSwg(BigDecimal.valueOf(600));
        vsA.setLengthCm(20.0);
        vsA.setBreadthCm(14.0);
        vsA.setHeightCm(7.5);
        itemA.setVariantSnapshot(vsA);

        OrderItem itemB = new OrderItem();
        itemB.setQuantity(1);
        OrderItem.VariantSnapshot vsB = new OrderItem.VariantSnapshot();
        vsB.setSwg(BigDecimal.valueOf(1800));
        vsB.setLengthCm(16.0);
        vsB.setBreadthCm(22.0); // breadth > length should normalize so length >= breadth
        vsB.setHeightCm(11.0);
        itemB.setVariantSnapshot(vsB);

        Order order = new Order();
        order.setItems(List.of(itemA, itemB));

        Order.Shipment pkg = shiprocketService.resolvePackage(order, order.getItems());
        assertEquals(3.0, pkg.getPackageWeightKg()); // 2*0.6 + 1.8 = 3.0 kg
        assertEquals(22.0, pkg.getLengthCm());       // max(20, 22)
        assertEquals(16.0, pkg.getBreadthCm());      // max(14, 16)
        assertEquals(26.0, pkg.getHeightCm());       // 2*7.5 + 11.0
    }

    @Test
    @DisplayName("Legacy order without snapshot dimensions falls back to live catalog ProductVariant")
    void testLegacyOrderCatalogFallback() {
        ProductVariant variant = new ProductVariant();
        variant.setId("v-legacy");
        variant.setSku("SKU-LEG");
        variant.setProductWeight(2.5);
        variant.setProductWeightUnit("kg");
        variant.setDimensions(List.of(new ProductDimensions(10.0, 5.0, 4.0, "inch")));

        Product product = new Product();
        product.setId("p-legacy");
        product.setVariants(List.of(variant));

        when(productRepository.findAllById(List.of("p-legacy").stream().collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new))))
                .thenReturn(List.of(product));

        OrderItem legacyItem = new OrderItem();
        legacyItem.setProductId("p-legacy");
        legacyItem.setVariantId("v-legacy");
        legacyItem.setQuantity(1);

        Order order = new Order();
        order.setItems(List.of(legacyItem));

        Order.Shipment pkg = shiprocketService.resolvePackage(order, order.getItems());
        assertEquals(25.4, pkg.getLengthCm());
        assertEquals(12.7, pkg.getBreadthCm());
        assertEquals(10.16, pkg.getHeightCm());
        assertEquals(2.5, pkg.getPackageWeightKg());
    }

    @Test
    @DisplayName("Missing catalog dimensions fall back safely to 15x12x10 cm and 0.5 kg per unit")
    void testSafetyDefaultFallback() {
        OrderItem blankItem = new OrderItem();
        blankItem.setQuantity(2);

        Order order = new Order();
        order.setItems(List.of(blankItem));

        Order.Shipment pkg = shiprocketService.resolvePackage(order, order.getItems());
        assertEquals(15.0, pkg.getLengthCm());
        assertEquals(12.0, pkg.getBreadthCm());
        assertEquals(20.0, pkg.getHeightCm());
        assertEquals(1.0, pkg.getPackageWeightKg());
    }
}

package com.ebs.biocrop.service.impl;

import com.ebs.biocrop.dto.response.ShiprocketOrderResult;
import com.ebs.biocrop.dto.response.ShiprocketServiceabilityResponse;
import com.ebs.biocrop.entity.Order;
import com.ebs.biocrop.entity.OrderAddressSnapshot;
import com.ebs.biocrop.entity.OrderItem;
import com.ebs.biocrop.entity.Product;
import com.ebs.biocrop.entity.ProductVariant;
import com.ebs.biocrop.exception.AppException;
import com.ebs.biocrop.repository.ProductRepository;
import com.ebs.biocrop.service.ShiprocketService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
public class ShiprocketServiceImpl implements ShiprocketService {

    private static final Logger log = LoggerFactory.getLogger(ShiprocketServiceImpl.class);
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final String REDIS_TOKEN_KEY = "shiprocket:auth:token";
    private static final String HTTP_USER_AGENT = "Mozilla/5.0 (compatible; ShiprocketAPIClient/1.0)";

    private final Environment environment;
    private final ObjectMapper objectMapper;
    private final StringRedisTemplate redisTemplate;
    private final HttpClient httpClient;

    @Autowired(required = false)
    private ProductRepository productRepository;

    @Value("${app.shiprocket.enabled:false}")
    private boolean enabled;

    @Value("${app.shiprocket.url:https://apiv2.shiprocket.in/v1/external}")
    private String baseUrl = "https://apiv2.shiprocket.in/v1/external";

    @Value("${app.shiprocket.email:}")
    private String email = "";

    @Value("${app.shiprocket.password:}")
    private String password = "";

    @Value("${app.shiprocket.pickup-location:}")
    private String pickupLocation = "";

    @Value("${app.shiprocket.pickup-pincode:}")
    private String pickupPincode = "";

    @Autowired
    public ShiprocketServiceImpl(Environment environment, ObjectMapper objectMapper, StringRedisTemplate redisTemplate) {
        this(environment, objectMapper, redisTemplate, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build());
    }

    public ShiprocketServiceImpl(Environment environment, ObjectMapper objectMapper, StringRedisTemplate redisTemplate, HttpClient httpClient) {
        this.environment = environment;
        this.objectMapper = objectMapper;
        this.redisTemplate = redisTemplate;
        this.httpClient = httpClient != null ? httpClient : HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public boolean isConfigured() {
        return enabled && email != null && !email.isBlank()
                && password != null && !password.isBlank()
                && !email.contains("placeholder");
    }

    private String getAuthToken() {
        if (!isConfigured()) {
            return null;
        }
        try {
            String cachedToken = redisTemplate.opsForValue().get(REDIS_TOKEN_KEY);
            if (cachedToken != null && !cachedToken.isBlank()) {
                return cachedToken;
            }
        } catch (Exception ignored) {
            // Redis cache fallback
        }

        try {
            Map<String, String> creds = Map.of("email", email, "password", password);
            String json = objectMapper.writeValueAsString(creds);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/auth/login"))
                    .version(HttpClient.Version.HTTP_1_1)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("User-Agent", HTTP_USER_AGENT)
                    .timeout(Duration.ofSeconds(12))
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                JsonNode root = objectMapper.readTree(response.body());
                String token = root.path("token").asText();
                if (token != null && !token.isBlank()) {
                    try {
                        redisTemplate.opsForValue().set(REDIS_TOKEN_KEY, token, Duration.ofDays(8));
                    } catch (Exception ignored) {}
                    return token;
                }
            }
            log.warn("Shiprocket auth login failed with status code [{}]: {}", response.statusCode(), response.body());
        } catch (Exception e) {
            log.error("Exception connecting to Shiprocket auth login: {}", e.getMessage());
        }
        return null;
    }

    @Override
    public ShiprocketServiceabilityResponse checkServiceability(String deliveryPincode, double weightKg, boolean isCod) {
        if (deliveryPincode == null || deliveryPincode.trim().length() != 6) {
            return new ShiprocketServiceabilityResponse(deliveryPincode, false, 0, "", 0.0, "Invalid pincode");
        }

        String token = getAuthToken();
        if (token != null) {
            try {
                String url = String.format("%s/courier/serviceability/?pickup_postcode=%s&delivery_postcode=%s&weight=%.2f&cod=%d",
                        baseUrl, pickupPincode, deliveryPincode.trim(), weightKg > 0 ? weightKg : 0.5, isCod ? 1 : 0);

                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(url))
                        .header("Content-Type", "application/json")
                        .header("Authorization", "Bearer " + token)
                        .timeout(Duration.ofSeconds(10))
                        .GET()
                        .build();

                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    JsonNode root = objectMapper.readTree(response.body());
                    JsonNode data = root.path("data");
                    JsonNode availableCouriers = data.path("available_courier_companies");
                    if (availableCouriers.isArray() && !availableCouriers.isEmpty()) {
                        JsonNode bestCourier = availableCouriers.get(0);
                        String courierName = bestCourier.path("courier_name").asText("Express Surface");
                        double rate = bestCourier.path("rate").asDouble(0.0);
                        int etd = bestCourier.path("estimated_delivery_days").asInt(4);
                        return new ShiprocketServiceabilityResponse(
                                deliveryPincode,
                                true,
                                etd > 0 ? etd : 3,
                                courierName,
                                rate,
                                "Delivery available via " + courierName
                        );
                    }
                }
            } catch (Exception e) {
                log.warn("Error calling Shiprocket serviceability API: {}", e.getMessage());
            }
        }

        if (!isDevelopmentProfile()) {
            return new ShiprocketServiceabilityResponse(
                    deliveryPincode, false, 0, "", 0.0,
                    "Shiprocket serviceability is not configured");
        }

        // Reliable default estimate for Indian postal codes
        int estimatedDays = deliveryPincode.startsWith("1") ? 2 : (deliveryPincode.startsWith("2") || deliveryPincode.startsWith("3")) ? 3 : 4;
        return new ShiprocketServiceabilityResponse(
                deliveryPincode,
                true,
                estimatedDays,
                "Delhivery Surface (Shiprocket)",
                0.0,
                "Delivery available in " + estimatedDays + " business days"
        );
    }

    @Override
    public ShiprocketOrderResult createNewOrder(Order order) {
        List<OrderItem> items = order.getItems() != null ? order.getItems() : List.of();
        Order.Shipment pkg = resolvePackage(order, items);
        return doCreateShiprocketShipment(order, null, items, pkg, false);
    }

    @Override
    public ShiprocketOrderResult assignAwbForShipment(long shipmentId, long shiprocketOrderId) {
        String token = getAuthToken();
        if (token != null && shipmentId > 0) {
            AwbAssignment awb = assignAwbWithCourier(shipmentId, token);
            if (awb != null && awb.awbCode() != null && !awb.awbCode().isBlank()) {
                String courier = (awb.courierName() != null && !awb.courierName().isBlank())
                        ? awb.courierName()
                        : "Shiprocket";
                return new ShiprocketOrderResult(
                        shiprocketOrderId,
                        shipmentId,
                        awb.awbCode(),
                        courier,
                        "1",
                        "https://shiprocket.co/tracking/" + awb.awbCode(),
                        "READY_FOR_PICKUP"
                );
            }
        }
        throw new AppException("Failed to assign Shiprocket AWB for shipment " + shipmentId, HttpStatus.BAD_GATEWAY);
    }

    @Override
    public String generateLabel(long shipmentId) {
        if (shipmentId <= 0) return null;
        String token = getAuthToken();
        if (token == null) return null;
        try {
            String json = objectMapper.writeValueAsString(Map.of("shipment_id", List.of(shipmentId)));
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/courier/generate/label"))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + token)
                    .timeout(Duration.ofSeconds(15))
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                JsonNode root = objectMapper.readTree(response.body());
                String labelUrl = root.path("label_url").asText("");
                if (!labelUrl.isBlank()) {
                    return labelUrl;
                }
            } else {
                log.warn("Shiprocket generate/label returned status [{}]: {}", response.statusCode(), response.body());
            }
        } catch (Exception e) {
            log.warn("Shiprocket generate/label error: {}", e.getMessage());
        }
        return null;
    }

    /**
     * Resolves actual Shiprocket package dimensions (cm) and weight (kg) from the ordered items'
     * checkout snapshots, falling back to live catalog ProductVariant records for legacy orders
     * and safe 15x12x10 cm / 0.5 kg defaults only when no catalog dimensions exist.
     */
    public Order.Shipment resolvePackage(Order order, List<OrderItem> items) {
        Order.Shipment pkg = new Order.Shipment();
        if (items == null || items.isEmpty()) {
            pkg.setPackageWeightKg(0.5);
            pkg.setLengthCm(15.0);
            pkg.setBreadthCm(12.0);
            pkg.setHeightCm(10.0);
            return pkg;
        }

        // Batch-load catalog products only for items missing snapshot dimensions or weight
        Map<String, Product> productCache = new HashMap<>();
        if (productRepository != null) {
            Set<String> idsToLoad = new LinkedHashSet<>();
            for (OrderItem item : items) {
                if (item == null || item.getProductId() == null) continue;
                OrderItem.VariantSnapshot vs = item.getVariantSnapshot();
                boolean hasDims = vs != null && isPositive(vs.getLengthCm()) && isPositive(vs.getBreadthCm()) && isPositive(vs.getHeightCm());
                boolean hasWeight = vs != null && ((vs.getSwg() != null && vs.getSwg().doubleValue() > 0) || isPositive(vs.getProductWeightGrams()));
                if (!hasDims || !hasWeight) {
                    idsToLoad.add(item.getProductId());
                }
            }
            if (!idsToLoad.isEmpty()) {
                for (Product p : productRepository.findAllById(idsToLoad)) {
                    if (p != null && p.getId() != null) {
                        productCache.put(p.getId(), p);
                    }
                }
            }
        }

        double totalWeightKg = 0.0;
        double maxLength = 0.0;
        double maxBreadth = 0.0;
        double totalHeight = 0.0;

        for (OrderItem item : items) {
            if (item == null) continue;
            int qty = item.getQuantity() != null && item.getQuantity() > 0 ? item.getQuantity() : 1;

            OrderItem.VariantSnapshot resolved = new OrderItem.VariantSnapshot();
            OrderItem.VariantSnapshot vs = item.getVariantSnapshot();
            if (vs != null) {
                resolved.setSwg(vs.getSwg());
                resolved.setProductWeightGrams(vs.getProductWeightGrams());
                resolved.setLengthCm(vs.getLengthCm());
                resolved.setBreadthCm(vs.getBreadthCm());
                resolved.setHeightCm(vs.getHeightCm());
            }

            boolean missingDims = !isPositive(resolved.getLengthCm()) || !isPositive(resolved.getBreadthCm()) || !isPositive(resolved.getHeightCm());
            boolean missingWeight = (resolved.getSwg() == null || resolved.getSwg().doubleValue() <= 0) && !isPositive(resolved.getProductWeightGrams());
            if ((missingDims || missingWeight) && item.getProductId() != null) {
                Product p = productCache.get(item.getProductId());
                ProductVariant matched = findMatchingVariant(p, item);
                if (matched != null) {
                    if (missingWeight && matched.getSwg() != null && matched.getSwg() > 0) {
                        resolved.setSwg(BigDecimal.valueOf(matched.getSwg()));
                    }
                    OrderItem.VariantSnapshot fallbackCopy = new OrderItem.VariantSnapshot();
                    OrderItem.VariantSnapshot.applyPackageFromVariant(fallbackCopy, matched);
                    if (missingWeight && !isPositive(resolved.getProductWeightGrams())) {
                        resolved.setProductWeightGrams(fallbackCopy.getProductWeightGrams());
                    }
                    if (missingDims) {
                        resolved.setLengthCm(fallbackCopy.getLengthCm());
                        resolved.setBreadthCm(fallbackCopy.getBreadthCm());
                        resolved.setHeightCm(fallbackCopy.getHeightCm());
                    }
                }
            }

            double unitGrams = 0.0;
            if (resolved.getSwg() != null && resolved.getSwg().doubleValue() > 0) {
                unitGrams = resolved.getSwg().doubleValue();
            } else if (isPositive(resolved.getProductWeightGrams())) {
                unitGrams = resolved.getProductWeightGrams();
            }
            double unitWeightKg = unitGrams > 0 ? (unitGrams / 1000.0) : 0.5;
            totalWeightKg += unitWeightKg * qty;

            double itemL = isPositive(resolved.getLengthCm()) ? resolved.getLengthCm() : 15.0;
            double itemB = isPositive(resolved.getBreadthCm()) ? resolved.getBreadthCm() : 12.0;
            double itemH = isPositive(resolved.getHeightCm()) ? resolved.getHeightCm() : 10.0;
            if (itemB > itemL) {
                double tmp = itemL;
                itemL = itemB;
                itemB = tmp;
            }
            maxLength = Math.max(maxLength, itemL);
            maxBreadth = Math.max(maxBreadth, itemB);
            totalHeight += itemH * qty;
        }

        pkg.setPackageWeightKg(Math.max(0.05, Math.round(totalWeightKg * 100.0) / 100.0));
        pkg.setLengthCm(Math.max(0.5, Math.round(maxLength * 100.0) / 100.0));
        pkg.setBreadthCm(Math.max(0.5, Math.round(maxBreadth * 100.0) / 100.0));
        pkg.setHeightCm(Math.max(0.5, Math.round(totalHeight * 100.0) / 100.0));
        return pkg;
    }

    private static ProductVariant findMatchingVariant(Product product, OrderItem item) {
        if (product == null || product.getVariants() == null || product.getVariants().isEmpty()) return null;
        for (ProductVariant v : product.getVariants()) {
            if (v == null) continue;
            if (item.getVariantId() != null && item.getVariantId().equals(v.getId())) return v;
            if (item.getVariantSku() != null && item.getVariantSku().equals(v.getSku())) return v;
        }
        return product.getVariants().stream().filter(Objects::nonNull).filter(ProductVariant::getIsDefault).findFirst()
                .orElse(product.getVariants().getFirst());
    }

    @Override
    public ShiprocketOrderResult createOrderAndShipment(Order order) {
        List<OrderItem> items = order.getItems() != null ? order.getItems() : List.of();
        return doCreateShiprocketShipment(order, null, items, resolvePackage(order, items), true);
    }

    @Override
    public ShiprocketOrderResult createFulfillmentShipment(Order order, String fulfillmentId) {
        Order.SellerFulfillment fulfillment = (order.getSellerFulfillments() == null ? List.<Order.SellerFulfillment>of() : order.getSellerFulfillments()).stream()
                .filter(f -> Objects.equals(f.getId(), fulfillmentId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Seller fulfillment [" + fulfillmentId + "] not found in order " + order.getId()));

        List<String> itemIds = fulfillment.getItemOrderIds() == null ? List.of() : fulfillment.getItemOrderIds();
        return createFulfillmentShipment(order, fulfillmentId, itemIds);
    }

    @Override
    public ShiprocketOrderResult createFulfillmentShipment(Order order, String fulfillmentId, List<String> itemIds) {
        return createFulfillmentShipment(order, fulfillmentId, itemIds, null);
    }

    @Override
    public ShiprocketOrderResult createFulfillmentShipment(Order order, String fulfillmentId, List<String> itemIds,
                                                            Order.Shipment packageDetails) {
        Order.SellerFulfillment fulfillment = (order.getSellerFulfillments() == null ? List.<Order.SellerFulfillment>of() : order.getSellerFulfillments()).stream()
                .filter(f -> Objects.equals(f.getId(), fulfillmentId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Seller fulfillment [" + fulfillmentId + "] not found in order " + order.getId()));
        List<OrderItem> items = (order.getItems() == null ? List.<OrderItem>of() : order.getItems()).stream()
                .filter(item -> itemIds != null && itemIds.contains(item.getItemOrderId()))
                .toList();

        return doCreateShiprocketShipment(order, fulfillment, items, packageDetails, true);
    }

    private ShiprocketOrderResult doCreateShiprocketShipment(Order order, Order.SellerFulfillment fulfillment,
                                                             List<OrderItem> items, Order.Shipment packageDetails,
                                                             boolean assignAwbNow) {
        String token = getAuthToken();
        OrderAddressSnapshot address = order.getShippingAddress();
        if (address == null) {
            address = order.getBillingAddress();
        }

        String recipientName = address == null ? null : address.getName();
        String recipientPhone = address == null ? null : address.getPhoneNumber();
        String pincode = address == null ? null : address.getPincode();
        String city = address == null ? null : address.getCityTehsil();
        String state = address == null ? null : address.getState();
        String village = address == null ? null : address.getVillageArea();

        if (!assignAwbNow) {
            if ((state == null || state.isBlank()) && pincode != null) {
                state = inferIndianStateFromPincode(pincode);
            }
            if ((city == null || city.isBlank()) && state != null && !state.isBlank()) {
                city = (address != null && address.getDistrict() != null && !address.getDistrict().isBlank())
                        ? address.getDistrict()
                        : state;
            }
            if ((village == null || village.isBlank()) && city != null && !city.isBlank()) {
                village = city;
            }
        }

        String externalOrderId = packageDetails != null && packageDetails.getBookingReference() != null
                ? packageDetails.getBookingReference()
                : fulfillment != null && fulfillment.getId() != null
                ? order.getOrderNumber() + "-F" + fulfillment.getId().substring(Math.max(0, fulfillment.getId().length() - 6))
                : order.getOrderNumber();

        if (token != null) {
            try {
                requireNonBlank(order.getOrderNumber(), "Order number");
                requireNonBlank(pickupLocation, "Shiprocket pickup location");
                requireNonBlank(recipientName, "Shipping recipient name");
                requireNonBlank(recipientPhone, "Shipping recipient phone");
                requireNonBlank(pincode, "Shipping pincode");
                requireNonBlank(city, "Shipping city");
                requireNonBlank(state, "Shipping state");
                requireNonBlank(village, "Shipping address line");
                if (order.getPlacedAt() == null) {
                    throw new AppException("Order placement timestamp is required for Shiprocket booking", HttpStatus.BAD_REQUEST);
                }
                if (items == null || items.isEmpty()) {
                    throw new AppException("A shipment must contain at least one order item", HttpStatus.BAD_REQUEST);
                }
                if (packageDetails == null || !isPositive(packageDetails.getPackageWeightKg())
                        || !isPositive(packageDetails.getLengthCm()) || !isPositive(packageDetails.getBreadthCm())
                        || !isPositive(packageDetails.getHeightCm())) {
                    throw new AppException("Package weight and dimensions are required for Shiprocket booking", HttpStatus.BAD_REQUEST);
                }
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("order_id", externalOrderId);
                payload.put("order_date", order.getPlacedAt().format(DATE_FORMATTER));
                payload.put("pickup_location", pickupLocation);

                payload.put("billing_customer_name", recipientName);
                payload.put("billing_last_name", "");
                payload.put("billing_address", village);
                payload.put("billing_address_2", (address != null && address.getAddress2() != null) ? address.getAddress2() : city);
                payload.put("billing_city", city);
                payload.put("billing_pincode", pincode);
                payload.put("billing_state", state);
                payload.put("billing_country", "India");
                payload.put("billing_email", "support@ebsbiocrop.com");
                payload.put("billing_phone", recipientPhone);
                payload.put("shipping_is_billing", true);

                List<Map<String, Object>> itemMaps = new ArrayList<>();
                BigDecimal amountAlreadyCollected = BigDecimal.ZERO;
                BigDecimal amountDueAtDelivery = BigDecimal.ZERO;
                for (OrderItem item : items) {
                    Map<String, Object> itemMap = new LinkedHashMap<>();
                    String itemTitle = item.getProductSnapshot() == null ? null : item.getProductSnapshot().getTitle();
                    String itemSku = item.getVariantSku() != null ? item.getVariantSku() : item.getProductSku();
                    requireNonBlank(itemTitle, "Order item product title");
                    requireNonBlank(itemSku, "Order item SKU");
                    itemMap.put("name", itemTitle);
                    itemMap.put("sku", itemSku);
                    int qty = item.getQuantity() == null ? 0 : item.getQuantity();
                    if (qty <= 0 || item.getUnitPrice() == null || item.getUnitPrice().signum() < 0) {
                        throw new AppException("Order item quantity and price must be valid for Shiprocket booking", HttpStatus.BAD_REQUEST);
                    }
                    double unitPrice = item.getUnitPrice().doubleValue();
                    itemMap.put("units", qty);
                    itemMap.put("selling_price", unitPrice);
                    itemMap.put("discount", 0);
                    itemMaps.add(itemMap);
                    amountAlreadyCollected = amountAlreadyCollected.add(item.getAdvanceAllocatedAtCheckout() == null
                            ? BigDecimal.ZERO : item.getAdvanceAllocatedAtCheckout());
                    amountDueAtDelivery = amountDueAtDelivery.add(item.getCodDueAtCheckout() == null
                            ? BigDecimal.ZERO : item.getCodDueAtCheckout());
                }
                payload.put("order_items", itemMaps);

                boolean hasCodDue = items.stream().anyMatch(i -> i.getCodDueAtCheckout() != null && i.getCodDueAtCheckout().signum() > 0);
                payload.put("payment_method", hasCodDue ? "COD" : "Prepaid");
                // Use the exact amount due for this package; fall back to sum of item totals
                // when checkout allocation fields are not populated (e.g. Fastrr orders).
                BigDecimal shipmentTotal = amountAlreadyCollected.add(amountDueAtDelivery).setScale(2, java.math.RoundingMode.HALF_UP);
                if (shipmentTotal.signum() <= 0) {
                    BigDecimal itemsSum = BigDecimal.ZERO;
                    for (OrderItem item : items) {
                        if (item.getLineTotal() != null && item.getLineTotal().signum() > 0) {
                            itemsSum = itemsSum.add(item.getLineTotal());
                        } else if (item.getUnitPrice() != null && item.getQuantity() != null) {
                            itemsSum = itemsSum.add(item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity())));
                        }
                    }
                    if (itemsSum.signum() > 0) {
                        shipmentTotal = itemsSum.setScale(2, java.math.RoundingMode.HALF_UP);
                    }
                }
                payload.put("sub_total", shipmentTotal);
                if (hasCodDue && amountAlreadyCollected.signum() > 0) {
                    if (amountAlreadyCollected.compareTo(shipmentTotal) >= 0) {
                        throw new AppException("The partial COD advance must be less than the package total", HttpStatus.BAD_REQUEST);
                    }
                    // Supported by Shiprocket's adhoc order API: the courier collects
                    // sub_total minus partial_cod_collected at delivery.
                    payload.put("partial_cod_collected", amountAlreadyCollected.setScale(2, java.math.RoundingMode.HALF_UP));
                }
                payload.put("length", packageDetails.getLengthCm());
                payload.put("breadth", packageDetails.getBreadthCm());
                payload.put("height", packageDetails.getHeightCm());
                payload.put("weight", packageDetails.getPackageWeightKg());

                String json = objectMapper.writeValueAsString(payload);
                HttpResponse<String> response = sendAdhocOrderRequest(json, token);
                if (response.statusCode() == 401 || response.statusCode() == 403) {
                    log.warn("Shiprocket adhoc order returned [{}] (server={}), refreshing auth token and retrying once...",
                            response.statusCode(), response.headers().firstValue("server").orElse("unknown"));
                    evictCachedToken();
                    String freshToken = getAuthToken();
                    if (freshToken != null && !freshToken.isBlank()) {
                        token = freshToken;
                        response = sendAdhocOrderRequest(json, token);
                    }
                }
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    JsonNode root = objectMapper.readTree(response.body());
                    long srOrderId = root.path("order_id").asLong(0L);
                    long shipmentId = root.path("shipment_id").asLong(0L);

                    // Shiprocket returns HTTP 200 with no order_id when pickup_location does not match,
                    // along with the valid pickup locations in data.data[].pickup_location.
                    if (srOrderId <= 0 || shipmentId <= 0) {
                        log.warn("Shiprocket adhoc order returned 200 without order_id/shipment_id: {}", response.body());
                        String resolvedPickup = extractValidPickupLocation(root);
                        if (resolvedPickup != null && !resolvedPickup.equals(payload.get("pickup_location"))) {
                            log.info("Retrying Shiprocket adhoc order [{}] with Shiprocket pickup_location [{}]",
                                    order.getOrderNumber(), resolvedPickup);
                            payload.put("pickup_location", resolvedPickup);
                            response = sendAdhocOrderRequest(objectMapper.writeValueAsString(payload), token);
                            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                                root = objectMapper.readTree(response.body());
                                srOrderId = root.path("order_id").asLong(0L);
                                shipmentId = root.path("shipment_id").asLong(0L);
                            }
                        }
                    }

                    if (srOrderId <= 0 || shipmentId <= 0) {
                        String srMessage = root.path("message").asText("Shiprocket did not return order_id/shipment_id");
                        log.warn("Shiprocket adhoc order creation rejected for [{}]: {} | body={}",
                                order.getOrderNumber(), srMessage, response.body());
                        throw new AppException("Shiprocket rejected order: " + srMessage, HttpStatus.BAD_GATEWAY);
                    }

                    String status = root.path("status").asText("NEW");

                    String awbCode = null;
                    String courier = "Shiprocket";
                    String resultStatus = status;
                    String trackingUrl = "https://shiprocket.co/tracking/" + externalOrderId;
                    if (assignAwbNow) {
                        AwbAssignment awb = assignAwbWithCourier(shipmentId, token);
                        if (awb != null) {
                            awbCode = awb.awbCode();
                            if (awb.courierName() != null && !awb.courierName().isBlank()) {
                                courier = awb.courierName();
                            }
                        }
                        if (awbCode != null && !awbCode.isBlank()) {
                            trackingUrl = "https://shiprocket.co/tracking/" + awbCode;
                            resultStatus = "READY_FOR_PICKUP";
                        }
                    }

                    log.info("Shiprocket order created for [{}] (fulfillment [{}], assignAwbNow={}). Order ID: {}, Shipment ID: {}, AWB: {}",
                            order.getOrderNumber(), fulfillment != null ? fulfillment.getId() : "ALL", assignAwbNow, srOrderId, shipmentId, awbCode);
                    return new ShiprocketOrderResult(srOrderId, shipmentId, awbCode, courier, "1", trackingUrl, resultStatus);
                } else {
                    log.warn("Shiprocket adhoc order creation returned status [{}]: {}", response.statusCode(), response.body());
                }
            } catch (Exception e) {
                log.error("Exception creating Shiprocket order: {}", e.getMessage(), e);
            }
        }

        if (!isDevelopmentProfile()) {
            throw new AppException("Shiprocket shipment booking is unavailable; integration failed or is not configured",
                    HttpStatus.SERVICE_UNAVAILABLE);
        }

        // Generated mock Shiprocket logistics result only in the dev profile.
        long mockSrOrderId = 10000000L + Math.abs((externalOrderId).hashCode() % 8999999L);
        long mockShipmentId = mockSrOrderId + 1;
        String mockAwb = "SRK" + (mockSrOrderId % 100000000L) + "IN";
        String courier = "Delhivery Surface (Shiprocket)";
        String trackingUrl = "https://shiprocket.co/tracking/" + mockAwb;

        log.info("[SHIPROCKET-MOCK] Generated logistics assignment: AWB [{}] via [{}] for order [{}] fulfillment [{}]",
                mockAwb, courier, order.getOrderNumber(), fulfillment != null ? fulfillment.getId() : "ALL");

        return new ShiprocketOrderResult(
                mockSrOrderId,
                mockShipmentId,
                mockAwb,
                courier,
                "10",
                trackingUrl,
                "READY_FOR_PICKUP"
        );
    }

    private HttpResponse<String> sendAdhocOrderRequest(String json, String token) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/orders/create/adhoc"))
                .version(HttpClient.Version.HTTP_1_1)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("User-Agent", HTTP_USER_AGENT)
                .header("Authorization", "Bearer " + token)
                .timeout(Duration.ofSeconds(15))
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private String extractValidPickupLocation(JsonNode root) {
        if (root == null) return null;
        JsonNode list = root.path("data").path("data");
        if (!list.isArray()) {
            list = root.path("data").path("shipping_address");
        }
        if (list.isArray()) {
            for (JsonNode item : list) {
                if (item.path("is_primary_location").asInt(0) == 1) {
                    String loc = item.path("pickup_location").asText("");
                    if (!loc.isBlank()) return loc;
                }
            }
            for (JsonNode item : list) {
                String loc = item.path("pickup_location").asText("");
                if (!loc.isBlank()) return loc;
            }
        }
        return null;
    }

    private void evictCachedToken() {
        try {
            redisTemplate.delete(REDIS_TOKEN_KEY);
        } catch (Exception ignored) {}
    }

    private void requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new AppException(field + " is required for Shiprocket booking", HttpStatus.BAD_REQUEST);
        }
    }

    private boolean isPositive(Double value) {
        return value != null && Double.isFinite(value) && value > 0;
    }

    private String inferIndianStateFromPincode(String pincode) {
        String digits = pincode == null ? "" : pincode.replaceAll("\\D", "");
        if (digits.length() < 2) return null;
        int prefix = Integer.parseInt(digits.substring(0, 2));
        if (prefix == 11) return "Delhi";
        if (prefix == 12 || prefix == 13) return "Haryana";
        if (prefix >= 14 && prefix <= 16) return "Punjab";
        if (prefix == 17) return "Himachal Pradesh";
        if (prefix == 18 || prefix == 19) return "Jammu and Kashmir";
        if (prefix >= 20 && prefix <= 28) return "Uttar Pradesh";
        if (prefix >= 30 && prefix <= 34) return "Rajasthan";
        if (prefix >= 36 && prefix <= 39) return "Gujarat";
        if (prefix >= 40 && prefix <= 44) return "Maharashtra";
        if (prefix >= 45 && prefix <= 48) return "Madhya Pradesh";
        if (prefix == 49) return "Chhattisgarh";
        if (prefix >= 50 && prefix <= 53) return "Telangana";
        if (prefix >= 56 && prefix <= 59) return "Karnataka";
        if (prefix >= 60 && prefix <= 64) return "Tamil Nadu";
        if (prefix >= 67 && prefix <= 69) return "Kerala";
        if (prefix >= 70 && prefix <= 74) return "West Bengal";
        if (prefix >= 75 && prefix <= 77) return "Odisha";
        if (prefix == 78) return "Assam";
        if (prefix == 79) return "Meghalaya";
        if (prefix >= 80 && prefix <= 85) return "Bihar";
        return null;
    }

    private record AwbAssignment(String awbCode, String courierName) {}

    private AwbAssignment assignAwbWithCourier(long shipmentId, String token) {
        try {
            Map<String, Object> payload = Map.of("shipment_id", shipmentId);
            String json = objectMapper.writeValueAsString(payload);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/courier/assign/awb"))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + token)
                    .timeout(Duration.ofSeconds(12))
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                JsonNode root = objectMapper.readTree(response.body());
                JsonNode data = root.path("response").path("data");
                String awb = data.path("awb_code").asText("");
                String courier = data.path("courier_name").asText("");
                if (!awb.isBlank()) {
                    return new AwbAssignment(awb, courier);
                }
            } else {
                log.warn("Shiprocket assign/awb returned status [{}]: {}", response.statusCode(), response.body());
            }
        } catch (Exception e) {
            log.warn("Shiprocket AWB assignment error: {}", e.getMessage());
        }
        return null;
    }

    @Override
    public String trackShipment(String awbCode) {
        if (awbCode == null || awbCode.isBlank()) return "{}";
        String body = sendShiprocketGet("/courier/track/awb/" + awbCode.trim());
        if (body != null) return body;
        if (!isDevelopmentProfile()) {
            return "{\"tracking\": {\"awb\": \"" + awbCode + "\", \"status\": \"UNAVAILABLE\"}}";
        }
        return "{\"tracking\": {\"awb\": \"" + awbCode + "\", \"status\": \"In Transit\", \"courier\": \"Delhivery Surface\"}}";
    }

    @Override
    public String trackByShipmentId(String shipmentId) {
        if (shipmentId == null || shipmentId.isBlank()) return "{}";
        String body = sendShiprocketGet("/courier/track/shipment/" + shipmentId.trim());
        return body != null ? body : "{}";
    }

    @Override
    public String getOrderDetails(long shiprocketOrderId) {
        if (shiprocketOrderId <= 0) return "{}";
        String body = sendShiprocketGet("/orders/show/" + shiprocketOrderId);
        return body != null ? body : "{}";
    }

    @Override
    public boolean cancelOrder(long shiprocketOrderId) {
        if (shiprocketOrderId <= 0 || !isConfigured()) return false;
        String token = getAuthToken();
        if (token == null) return false;
        try {
            String json = objectMapper.writeValueAsString(Map.of("ids", List.of(shiprocketOrderId)));
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/orders/cancel"))
                    .version(HttpClient.Version.HTTP_1_1)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("User-Agent", HTTP_USER_AGENT)
                    .header("Authorization", "Bearer " + token)
                    .timeout(Duration.ofSeconds(12))
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                log.info("Cancelled Shiprocket order [{}]", shiprocketOrderId);
                return true;
            }
            log.warn("Shiprocket cancelOrder [{}] returned status [{}]: {}", shiprocketOrderId, response.statusCode(), response.body());
        } catch (Exception ex) {
            log.warn("Shiprocket cancelOrder [{}] failed: {}", shiprocketOrderId, ex.getMessage());
        }
        return false;
    }

    private String sendShiprocketGet(String path) {
        String token = getAuthToken();
        if (token == null) return null;
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + path))
                    .version(HttpClient.Version.HTTP_1_1)
                    .header("Accept", "application/json")
                    .header("User-Agent", HTTP_USER_AGENT)
                    .header("Authorization", "Bearer " + token)
                    .timeout(Duration.ofSeconds(10))
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() == 401 || response.statusCode() == 403) {
                evictCachedToken();
                String freshToken = getAuthToken();
                if (freshToken != null) {
                    HttpRequest retry = HttpRequest.newBuilder()
                            .uri(URI.create(baseUrl + path))
                            .version(HttpClient.Version.HTTP_1_1)
                            .header("Accept", "application/json")
                            .header("User-Agent", HTTP_USER_AGENT)
                            .header("Authorization", "Bearer " + freshToken)
                            .timeout(Duration.ofSeconds(10))
                            .GET()
                            .build();
                    response = httpClient.send(retry, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                }
            }
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return response.body();
            }
            if (response.statusCode() == 404 && path.startsWith("/orders/show/")) {
                log.info("Shiprocket order {} returned 404 (not found / cancelled)", path);
                return "{\"not_found\":true}";
            }
            log.warn("Shiprocket GET {} returned [{}]: {}", path, response.statusCode(), response.body());
        } catch (Exception ex) {
            log.warn("Shiprocket GET {} failed: {}", path, ex.getMessage());
        }
        return null;
    }

    private boolean isDevelopmentProfile() {
        return environment != null && environment.acceptsProfiles(Profiles.of("dev"));
    }
}

package com.ebs.biocrop.service;

import com.ebs.biocrop.dto.response.ShiprocketOrderResult;
import com.ebs.biocrop.entity.Order;
import com.ebs.biocrop.entity.OrderItem;
import com.ebs.biocrop.entity.OrderStatusEvent;
import com.ebs.biocrop.entity.Product;
import com.ebs.biocrop.entity.enums.OrderStatus;
import com.ebs.biocrop.entity.enums.ShipmentStatus;
import com.ebs.biocrop.exception.AppException;
import com.ebs.biocrop.exception.ResourceNotFoundException;
import com.ebs.biocrop.repository.OrderRepository;
import com.ebs.biocrop.websocket.WebSocketService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * Orchestrates Shiprocket order lifecycle:
 * - Newly created / confirmed orders are pushed to Shiprocket "New" (without AWB).
 * - Explicit shipment booking assigns courier & AWB ("Ready to Ship").
 * - Label generation, live tracking sync, and RTO inventory restocking.
 */
@Service
public class ShiprocketOrderService {

    private static final Logger log = LoggerFactory.getLogger(ShiprocketOrderService.class);

    private final ShiprocketService shiprocketService;
    private final OrderRepository orderRepository;
    private final MongoTemplate mongoTemplate;
    private final ObjectMapper objectMapper;
    private final WebSocketService webSocketService;

    public ShiprocketOrderService(
            ShiprocketService shiprocketService,
            OrderRepository orderRepository,
            MongoTemplate mongoTemplate,
            ObjectMapper objectMapper,
            WebSocketService webSocketService) {
        this.shiprocketService = shiprocketService;
        this.orderRepository = orderRepository;
        this.mongoTemplate = mongoTemplate;
        this.objectMapper = objectMapper;
        this.webSocketService = webSocketService;
    }

    public record LabelDownloadResult(
            String orderId,
            String orderNumber,
            String waybill,
            String labelUrl,
            String overallStatus,
            boolean transitionedToPacked,
            byte[] pdfBytes
    ) {}

    public boolean isConfigured() {
        return shiprocketService != null && shiprocketService.isConfigured();
    }

    /** Confirms a pending order and creates it in Shiprocket "New" tab (no AWB assigned yet). */
    public Order confirmOrder(String actorId, String orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));
        if (OrderStatus.CANCELLED.name().equalsIgnoreCase(order.getOverallStatus())) {
            throw new AppException("Cannot confirm a cancelled order", HttpStatus.CONFLICT);
        }
        order.setOverallStatus(OrderStatus.CONFIRMED.name());
        for (Order.SellerFulfillment sf : order.getSellerFulfillments()) {
            sf.setStatus(OrderStatus.CONFIRMED.name());
            if (sf.getAcceptedAt() == null) sf.setAcceptedAt(LocalDateTime.now());
        }
        OrderStatusEvent evt = new OrderStatusEvent();
        evt.setStatus(OrderStatus.CONFIRMED.name());
        evt.setOccurredAt(LocalDateTime.now());
        evt.setActor(hasText(actorId) ? actorId : "ADMIN");
        evt.setNote("Order confirmed for Shiprocket");
        order.getStatusHistory().add(evt);
        order.setUpdatedAt(LocalDateTime.now());
        Order saved = orderRepository.save(order);
        broadcastOrderUpdate(saved, "ORDER_CONFIRMED");
        return isConfigured() ? pushNewOrder(saved) : saved;
    }

    /** Schedules asynchronous creation of confirmed orders in Shiprocket "New" after commit. */
    public void pushNewOrdersAsync(List<Order> orders) {
        if (!isConfigured() || orders == null || orders.isEmpty()) {
            return;
        }
        List<String> orderIds = orders.stream()
                .filter(o -> o != null && hasText(o.getId())
                        && (OrderStatus.CONFIRMED.name().equalsIgnoreCase(o.getOverallStatus())
                        || OrderStatus.PENDING.name().equalsIgnoreCase(o.getOverallStatus())))
                .map(Order::getId)
                .toList();
        if (orderIds.isEmpty()) {
            return;
        }
        Runnable task = () -> CompletableFuture.runAsync(() -> {
            for (String orderId : orderIds) {
                try {
                    orderRepository.findById(orderId).ifPresent(this::pushNewOrder);
                } catch (Exception ex) {
                    log.warn("[SHIPROCKET] Async push failed for order {}: {}", orderId, ex.getMessage());
                }
            }
        });
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    /** Creates the order in Shiprocket "New" tab (no AWB / courier assigned yet). */
    public Order pushNewOrder(Order order) {
        if (!isConfigured() || order == null) {
            return order;
        }
        Order.SellerFulfillment fulfillment = ensurePrimaryFulfillment(order);
        Order.Shipment shipment = ensurePrimaryShipment(fulfillment);
        if (hasText(shipment.getBookingReference()) && shipment.getBookingReference().startsWith("SR:")) {
            return order;
        }
        if (hasText(shipment.getTrackingNumber())) {
            return order;
        }
        try {
            ShiprocketOrderResult result = shiprocketService.createNewOrder(order);
            if (result == null || result.shipmentId() <= 0) {
                return order;
            }
            shipment.setShipmentId(String.valueOf(result.shipmentId()));
            shipment.setBookingReference("SR:" + result.shiprocketOrderId());
            shipment.setCarrier("Shiprocket");
            shipment.setStatus("NEW");
            shipment.setLastTrackingUpdateAt(LocalDateTime.now());
            shipment.setLastTrackingDescription("Order created in Shiprocket (New)");
            order.setUpdatedAt(LocalDateTime.now());
            Order saved = orderRepository.save(order);
            broadcastOrderUpdate(saved, "SHIPROCKET_ORDER_CREATED");
            return saved;
        } catch (Exception ex) {
            log.warn("[SHIPROCKET] Could not create New order for {}: {}", order.getOrderNumber(), ex.getMessage());
            return order;
        }
    }

    /** Explicitly books shipment & assigns AWB in Shiprocket ("Ready to Ship"). */
    public Order bookShipmentAndAssignAwb(String actorId, String orderId) {
        return bookShipmentAndAssignAwb(actorId, orderId, null);
    }

    /** Books shipment & assigns AWB for a specific fulfillment, enforcing seller ownership when fulfillmentId is provided. */
    public Order bookShipmentAndAssignAwb(String actorId, String orderId, String fulfillmentId) {
        if (!isConfigured()) {
            throw new AppException("Shiprocket is not configured", HttpStatus.SERVICE_UNAVAILABLE);
        }
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));
        if (OrderStatus.CANCELLED.name().equalsIgnoreCase(order.getOverallStatus())) {
            throw new AppException("Cannot ship a cancelled order", HttpStatus.CONFLICT);
        }

        Order.SellerFulfillment fulfillment;
        if (hasText(fulfillmentId)) {
            fulfillment = (order.getSellerFulfillments() == null ? List.<Order.SellerFulfillment>of() : order.getSellerFulfillments())
                    .stream()
                    .filter(sf -> fulfillmentId.equals(sf.getId()))
                    .findFirst()
                    .orElseThrow(() -> new ResourceNotFoundException("SellerFulfillment", "id", fulfillmentId));
            if (hasText(actorId) && !actorId.equals(fulfillment.getSellerId())) {
                throw new AppException("You do not have permission to book shipment for this fulfillment", HttpStatus.FORBIDDEN);
            }
        } else {
            fulfillment = ensurePrimaryFulfillment(order);
        }
        Order.Shipment shipment = ensurePrimaryShipment(fulfillment);
        if (hasText(shipment.getTrackingNumber())) {
            return order;
        }

        ShiprocketOrderResult result;
        long existingShipmentId = parseLongOrZero(shipment.getShipmentId());
        long existingSrOrderId = parseSrOrderId(shipment.getBookingReference());
        if (existingShipmentId > 0) {
            result = shiprocketService.assignAwbForShipment(existingShipmentId, existingSrOrderId);
        } else {
            result = shiprocketService.createOrderAndShipment(order);
        }

        if (result == null || !hasText(result.awbCode())) {
            throw new AppException("Shiprocket did not return an AWB code", HttpStatus.BAD_GATEWAY);
        }

        shipment.setShipmentId(String.valueOf(result.shipmentId()));
        if (result.shiprocketOrderId() > 0) {
            shipment.setBookingReference("SR:" + result.shiprocketOrderId());
        }
        shipment.setTrackingNumber(result.awbCode());
        shipment.setTrackingUrl("https://shiprocket.co/tracking/" + result.awbCode());
        shipment.setCarrier(hasText(result.courierName()) ? result.courierName() : "Shiprocket");
        shipment.setStatus("READY_FOR_PICKUP");
        shipment.setLastTrackingUpdateAt(LocalDateTime.now());
        shipment.setLastTrackingDescription("AWB assigned via Shiprocket (" + shipment.getCarrier() + ")");

        String labelUrl = shiprocketService.generateLabel(result.shipmentId());
        if (hasText(labelUrl)) {
            shipment.setLabelReference(labelUrl);
            shipment.setLabelCreatedAt(LocalDateTime.now());
        }

        order.setUpdatedAt(LocalDateTime.now());
        Order saved = orderRepository.save(order);
        broadcastOrderUpdate(saved, "SHIPROCKET_AWB_ASSIGNED");
        return saved;
    }

    /** Generates/returns Shiprocket label URL and marks order PACKED. */
    public LabelDownloadResult getLabelInfoAndMarkPacked(String actorId, String orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));
        Order.SellerFulfillment sf = ensurePrimaryFulfillment(order);
        Order.Shipment shipment = ensurePrimaryShipment(sf);

        if (!hasText(shipment.getLabelReference()) && isConfigured()) {
            long srShipmentId = parseLongOrZero(shipment.getShipmentId());
            if (srShipmentId > 0) {
                String labelUrl = shiprocketService.generateLabel(srShipmentId);
                if (hasText(labelUrl)) {
                    shipment.setLabelReference(labelUrl);
                    shipment.setLabelCreatedAt(LocalDateTime.now());
                }
            }
        }

        boolean transitioned = false;
        if (!OrderStatus.PACKED.name().equalsIgnoreCase(order.getOverallStatus())
                && !OrderStatus.DISPATCHED.name().equalsIgnoreCase(order.getOverallStatus())
                && !OrderStatus.DELIVERED.name().equalsIgnoreCase(order.getOverallStatus())) {
            order.setOverallStatus(OrderStatus.PACKED.name());
            sf.setStatus(OrderStatus.PACKED.name());
            transitioned = true;
        }
        shipment.setLabelDownloadedAt(LocalDateTime.now());
        shipment.setLabelDownloadedBy(hasText(actorId) ? actorId : "ADMIN");
        order.setUpdatedAt(LocalDateTime.now());
        Order saved = orderRepository.save(order);
        if (transitioned) {
            broadcastOrderUpdate(saved, "ORDER_PACKED");
        }
        return new LabelDownloadResult(
                saved.getId(),
                saved.getOrderNumber(),
                shipment.getTrackingNumber(),
                shipment.getLabelReference(),
                saved.getOverallStatus(),
                transitioned,
                null
        );
    }

    /** Background-syncs non-terminal orders that haven't been checked in the last 20 seconds. */
    public void syncActiveOrdersAsync(List<Order> orders) {
        if (!isConfigured() || orders == null || orders.isEmpty()) return;
        List<String> ids = orders.stream()
                .filter(o -> o != null && hasText(o.getId()))
                .filter(o -> {
                    String st = o.getOverallStatus();
                    return !OrderStatus.DELIVERED.name().equalsIgnoreCase(st)
                            && !OrderStatus.CANCELLED.name().equalsIgnoreCase(st)
                            && !OrderStatus.RTO_DELIVERED.name().equalsIgnoreCase(st);
                })
                .map(Order::getId)
                .limit(10)
                .toList();
        if (ids.isEmpty()) return;
        CompletableFuture.runAsync(() -> {
            for (String id : ids) {
                try {
                    orderRepository.findById(id).ifPresent(this::syncTrackingIfStale);
                } catch (Exception ignored) {}
            }
        });
    }

    /**
     * Lightweight live sync called when a customer opens/refreshes Order Detail.
     * Throttled to at most once every 20 seconds per order; skipped for terminal states.
     */
    public Order syncTrackingIfStale(Order order) {
        if (!isConfigured() || order == null || !hasText(order.getId())) {
            return order;
        }
        String status = order.getOverallStatus();
        if (OrderStatus.DELIVERED.name().equalsIgnoreCase(status)
                || OrderStatus.CANCELLED.name().equalsIgnoreCase(status)
                || OrderStatus.RTO_DELIVERED.name().equalsIgnoreCase(status)) {
            return order;
        }
        Order.SellerFulfillment sf = ensurePrimaryFulfillment(order);
        Order.Shipment shipment = ensurePrimaryShipment(sf);
        if (!hasText(shipment.getTrackingNumber()) && !hasText(shipment.getShipmentId())) {
            return order;
        }
        if (shipment.getLastTrackingUpdateAt() != null
                && shipment.getLastTrackingUpdateAt().isAfter(LocalDateTime.now().minusSeconds(20))
                && hasText(shipment.getTrackingNumber())) {
            return order;
        }
        return syncTrackingOnOrder(order, sf, shipment);
    }

    /** Refreshes live tracking state, AWB, courier, trackingUrl, ETD, and scans from Shiprocket. */
    public Order syncTrackingForOrder(String orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));
        if (!isConfigured()) {
            return order;
        }
        Order.SellerFulfillment sf = ensurePrimaryFulfillment(order);
        Order.Shipment shipment = ensurePrimaryShipment(sf);
        return syncTrackingOnOrder(order, sf, shipment);
    }

    /** Best-effort async cancellation of the corresponding Shiprocket order when cancelled in Website or Seller Hub. */
    public void cancelInShiprocketAsync(Order order) {
        if (!isConfigured() || order == null) return;
        Order.SellerFulfillment sf = ensurePrimaryFulfillment(order);
        Order.Shipment shipment = ensurePrimaryShipment(sf);
        long srOrderId = parseSrOrderId(shipment.getBookingReference());
        if (srOrderId <= 0) return;
        CompletableFuture.runAsync(() -> shiprocketService.cancelOrder(srOrderId));
    }

    private Order syncTrackingOnOrder(Order order, Order.SellerFulfillment sf, Order.Shipment shipment) {
        String awb = shipment.getTrackingNumber();
        String srShipmentId = shipment.getShipmentId();
        long srOrderId = parseSrOrderId(shipment.getBookingReference());
        if (!hasText(awb) && !hasText(srShipmentId) && srOrderId <= 0) {
            return order;
        }
        try {
            // 1. Check Shiprocket order-level status first (detects full order cancellation in Shiprocket)
            if (srOrderId > 0) {
                String orderRaw = shiprocketService.getOrderDetails(srOrderId);
                if (hasText(orderRaw)) {
                    JsonNode orderRoot = objectMapper.readTree(orderRaw);
                    if (orderRoot.path("not_found").asBoolean(false)) {
                        return markOrderCancelledFromShiprocket(order, sf, shipment);
                    }
                    JsonNode orderData = orderRoot.path("data");
                    String srStatus = orderData.path("status").asText("").trim().toUpperCase(Locale.ROOT);
                    int srStatusCode = orderData.path("status_code").asInt(-1);
                    if (srStatus.contains("CANCEL") || srStatusCode == 5) {
                        return markOrderCancelledFromShiprocket(order, sf, shipment);
                    }
                }
            }

            // 2. Prefer trackByShipmentId so cancelled/reassigned AWBs on the same shipment are detected immediately
            if (!hasText(awb) && !hasText(srShipmentId)) {
                return order;
            }
            String raw = hasText(srShipmentId)
                    ? shiprocketService.trackByShipmentId(srShipmentId)
                    : shiprocketService.trackShipment(awb);
            if (!hasText(raw)) {
                return order;
            }
            JsonNode root = objectMapper.readTree(raw);
            JsonNode trackingData = root.path("tracking_data");
            JsonNode trackArr = trackingData.path("shipment_track");
            int trackStatus = trackingData.path("track_status").asInt(1);
            boolean changed = false;

            // If Shiprocket says track_status == 0 (no active shipment/AWB) while we still hold an old AWB,
            // the shipment was cancelled in Shiprocket and returned to "New".
            if (trackStatus == 0 && hasText(shipment.getTrackingNumber())
                    && (!trackArr.isArray() || trackArr.isEmpty())) {
                clearCancelledShipment(order, sf, shipment);
                changed = true;
            }

            String trackUrl = trackingData.path("track_url").asText("").trim();
            String etd = trackingData.path("etd").asText("").trim();

            if (trackArr.isArray() && !trackArr.isEmpty()) {
                JsonNode track = trackArr.get(0);
                String fetchedAwb = track.path("awb_code").asText("").trim();
                String currentStatus = track.path("current_status").asText("").trim();
                String courierName = track.path("courier_name").asText("").trim();
                String edd = track.path("edd").asText("").trim();
                String upperStatus = currentStatus.toUpperCase(Locale.ROOT);

                if (upperStatus.contains("CANCEL")) {
                    if (hasText(shipment.getTrackingNumber())
                            || !"NEW".equalsIgnoreCase(shipment.getStatus())
                            || OrderStatus.PACKED.name().equalsIgnoreCase(order.getOverallStatus())) {
                        clearCancelledShipment(order, sf, shipment);
                        changed = true;
                    }
                } else {
                    if (hasText(fetchedAwb) && !fetchedAwb.equals(shipment.getTrackingNumber())) {
                        shipment.setTrackingNumber(fetchedAwb);
                        awb = fetchedAwb;
                        changed = true;
                    } else if (!hasText(fetchedAwb) && hasText(shipment.getTrackingNumber())) {
                        clearCancelledShipment(order, sf, shipment);
                        changed = true;
                    }
                    if (hasText(awb)) {
                        if (hasText(courierName) && !courierName.equals(shipment.getCarrier())) {
                            shipment.setCarrier(courierName);
                            changed = true;
                        }
                        String resolvedTrackUrl = hasText(trackUrl)
                                ? trackUrl
                                : "https://shiprocket.co/tracking/" + awb;
                        if (!resolvedTrackUrl.equals(shipment.getTrackingUrl())) {
                            shipment.setTrackingUrl(resolvedTrackUrl);
                            changed = true;
                        }
                        String resolvedEtd = hasText(edd) ? edd : etd;
                        if (hasText(resolvedEtd) && !resolvedEtd.equals(shipment.getEstimatedDeliveryDate())) {
                            shipment.setEstimatedDeliveryDate(resolvedEtd);
                            changed = true;
                        }
                    }
                    if (hasText(currentStatus) && hasText(awb)) {
                        shipment.setLastTrackingDescription(currentStatus);
                        shipment.setLastTrackingUpdateAt(LocalDateTime.now());
                        if (upperStatus.contains("DELIVERED") && !upperStatus.contains("RTO")) {
                            shipment.setStatus(ShipmentStatus.DELIVERED.name());
                            if (shipment.getDeliveredAt() == null) shipment.setDeliveredAt(LocalDateTime.now());
                            order.setOverallStatus(OrderStatus.DELIVERED.name());
                            sf.setStatus(OrderStatus.DELIVERED.name());
                        } else if (upperStatus.contains("RTO") && upperStatus.contains("DELIVERED")) {
                            shipment.setStatus(ShipmentStatus.RTO.name());
                            order.setOverallStatus(OrderStatus.RTO_DELIVERED.name());
                        } else if (upperStatus.contains("RTO")) {
                            shipment.setStatus(ShipmentStatus.RTO.name());
                            order.setOverallStatus(OrderStatus.RTO_INITIATED.name());
                        } else if (upperStatus.contains("OUT FOR DELIVERY")) {
                            shipment.setStatus(ShipmentStatus.OUT_FOR_DELIVERY.name());
                            order.setOverallStatus(OrderStatus.OUT_FOR_DELIVERY.name());
                            sf.setStatus(OrderStatus.OUT_FOR_DELIVERY.name());
                        } else if (upperStatus.contains("IN TRANSIT") || upperStatus.contains("TRANSIT") || upperStatus.contains("PICKED") || upperStatus.contains("SHIPPED")) {
                            shipment.setStatus(ShipmentStatus.IN_TRANSIT.name());
                            order.setOverallStatus(OrderStatus.DISPATCHED.name());
                            sf.setStatus(OrderStatus.DISPATCHED.name());
                        } else if (upperStatus.contains("PICKUP") || upperStatus.contains("MANIFEST") || upperStatus.contains("READY") || upperStatus.contains("AWB")) {
                            shipment.setStatus("READY_FOR_PICKUP");
                            if (OrderStatus.PENDING.name().equalsIgnoreCase(order.getOverallStatus())
                                    || OrderStatus.CONFIRMED.name().equalsIgnoreCase(order.getOverallStatus())) {
                                order.setOverallStatus(OrderStatus.PACKED.name());
                                sf.setStatus(OrderStatus.PACKED.name());
                            }
                        }
                        changed = true;
                    }
                }
            }

            if (hasText(shipment.getTrackingNumber())) {
                JsonNode activities = trackingData.path("shipment_track_activities");
                if (activities.isArray() && !activities.isEmpty()) {
                    List<Order.TrackingScan> scans = new ArrayList<>();
                    for (JsonNode act : activities) {
                        Order.TrackingScan scan = new Order.TrackingScan();
                        scan.setStatus(act.path("sr-status-label").asText(act.path("status").asText("Shipment Update")));
                        scan.setInstructions(act.path("activity").asText(""));
                        scan.setLocation(act.path("location").asText(""));
                        String dateStr = act.path("date").asText("").trim();
                        if (hasText(dateStr)) {
                            try {
                                scan.setScannedAt(LocalDateTime.parse(dateStr.replace(' ', 'T')));
                            } catch (Exception ignored) { }
                        }
                        scans.add(scan);
                    }
                    if (!scans.isEmpty()) {
                        Collections.reverse(scans);
                        shipment.setTrackingEvents(scans);
                        changed = true;
                    }
                }
            }

            if (changed) {
                shipment.setLastTrackingUpdateAt(LocalDateTime.now());
                order.setUpdatedAt(LocalDateTime.now());
                Order saved = orderRepository.save(order);
                broadcastOrderUpdate(saved, "TRACKING_SYNCED");
                return saved;
            }
        } catch (Exception ex) {
            log.warn("[SHIPROCKET] Tracking sync failed for order {}: {}", order.getOrderNumber(), ex.getMessage());
        }
        return order;
    }

    private Order markOrderCancelledFromShiprocket(Order order, Order.SellerFulfillment sf, Order.Shipment shipment) {
        clearCancelledShipment(order, sf, shipment);
        shipment.setStatus("CANCELLED");
        shipment.setLastTrackingDescription("Order cancelled in Shiprocket");
        order.setOverallStatus(OrderStatus.CANCELLED.name());
        sf.setStatus(OrderStatus.CANCELLED.name());
        if (order.getItems() != null) {
            for (OrderItem item : order.getItems()) {
                item.setItemStatus(OrderStatus.CANCELLED.name());
            }
        }
        boolean shouldReleaseStock = Boolean.TRUE.equals(order.getStockReserved()) && order.getItems() != null;
        if (shouldReleaseStock) {
            order.setStockReserved(false);
        }
        order.setCancelledAt(LocalDateTime.now());
        OrderStatusEvent evt = new OrderStatusEvent();
        evt.setStatus(OrderStatus.CANCELLED.name());
        evt.setOccurredAt(LocalDateTime.now());
        evt.setActor("SHIPROCKET");
        evt.setNote("Order cancelled in Shiprocket");
        order.getStatusHistory().add(evt);
        order.setUpdatedAt(LocalDateTime.now());
        Order saved = orderRepository.save(order);
        if (shouldReleaseStock) {
            for (OrderItem item : saved.getItems()) {
                if (hasText(item.getProductId()) && hasText(item.getVariantId())
                        && item.getQuantity() != null && item.getQuantity() > 0) {
                    Query q = Query.query(Criteria.where("_id").is(item.getProductId())
                            .and("variants._id").is(item.getVariantId()));
                    mongoTemplate.updateFirst(q,
                            new Update().inc("variants.$.stock", item.getQuantity()).set("isAvailable", true).inc("version", 1),
                            Product.class);
                }
            }
        }
        broadcastOrderUpdate(saved, "ORDER_CANCELLED");
        return saved;
    }

    private void clearCancelledShipment(Order order, Order.SellerFulfillment sf, Order.Shipment shipment) {
        shipment.setTrackingNumber(null);
        shipment.setTrackingUrl(null);
        shipment.setLabelReference(null);
        shipment.setEstimatedDeliveryDate(null);
        shipment.setCarrier("Shiprocket");
        shipment.setStatus("NEW");
        shipment.setLastTrackingDescription("Shipment cancelled in Shiprocket — awaiting new courier");
        shipment.setTrackingEvents(new ArrayList<>());
        if (OrderStatus.PACKED.name().equalsIgnoreCase(order.getOverallStatus())
                || OrderStatus.DISPATCHED.name().equalsIgnoreCase(order.getOverallStatus())) {
            order.setOverallStatus(OrderStatus.CONFIRMED.name());
            sf.setStatus(OrderStatus.CONFIRMED.name());
        }
    }

    /** Verifies RTO return receipt and restocks returned quantities into product variant inventory. */
    public Order restockRtoOrder(String actorId, String orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));
        Order.SellerFulfillment sf = ensurePrimaryFulfillment(order);
        Order.Shipment shipment = ensurePrimaryShipment(sf);
        if (Boolean.TRUE.equals(shipment.getRtoRestocked())) {
            return order;
        }
        shipment.setRtoRestocked(true);
        shipment.setRtoRestockedAt(LocalDateTime.now());
        order.setOverallStatus(OrderStatus.RTO_DELIVERED.name());
        sf.setStatus(OrderStatus.RTO_DELIVERED.name());
        OrderStatusEvent evt = new OrderStatusEvent();
        evt.setStatus(OrderStatus.RTO_DELIVERED.name());
        evt.setOccurredAt(LocalDateTime.now());
        evt.setActor(hasText(actorId) ? actorId : "ADMIN");
        evt.setNote("RTO return received and inventory restocked");
        order.getStatusHistory().add(evt);
        order.setUpdatedAt(LocalDateTime.now());
        Order saved = orderRepository.save(order);
        for (OrderItem item : saved.getItems()) {
            if (hasText(item.getProductId()) && hasText(item.getVariantId()) && item.getQuantity() != null && item.getQuantity() > 0) {
                Query q = Query.query(Criteria.where("_id").is(item.getProductId())
                        .and("variants._id").is(item.getVariantId()));
                mongoTemplate.updateFirst(q,
                        new Update().inc("variants.$.stock", item.getQuantity()).set("isAvailable", true).inc("version", 1),
                        Product.class);
            }
        }
        broadcastOrderUpdate(saved, "RTO_RESTOCKED");
        return saved;
    }

    private Order.SellerFulfillment ensurePrimaryFulfillment(Order order) {
        if (order.getSellerFulfillments() == null) {
            order.setSellerFulfillments(new ArrayList<>());
        }
        if (!order.getSellerFulfillments().isEmpty()) {
            return order.getSellerFulfillments().get(0);
        }
        Order.SellerFulfillment sf = new Order.SellerFulfillment();
        sf.setId("fulfill-" + (hasText(order.getOrderNumber()) ? order.getOrderNumber() : UUID.randomUUID().toString().substring(0, 8)));
        sf.setSellerId("platform");
        sf.setStatus(hasText(order.getOverallStatus()) ? order.getOverallStatus() : OrderStatus.CONFIRMED.name());
        order.getSellerFulfillments().add(sf);
        return sf;
    }

    private Order.Shipment ensurePrimaryShipment(Order.SellerFulfillment sf) {
        if (sf.getShipments() == null) {
            sf.setShipments(new ArrayList<>());
        }
        if (!sf.getShipments().isEmpty()) {
            return sf.getShipments().get(0);
        }
        Order.Shipment shipment = new Order.Shipment();
        shipment.setStatus(ShipmentStatus.PENDING.name());
        sf.getShipments().add(shipment);
        return shipment;
    }

    private long parseLongOrZero(String raw) {
        if (!hasText(raw)) return 0L;
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private long parseSrOrderId(String bookingRef) {
        if (!hasText(bookingRef)) return 0L;
        String trimmed = bookingRef.trim();
        if (trimmed.startsWith("SR:")) {
            return parseLongOrZero(trimmed.substring(3));
        }
        return parseLongOrZero(trimmed);
    }

    private void broadcastOrderUpdate(Order order, String eventType) {
        if (webSocketService == null || order == null) return;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", eventType);
        payload.put("orderId", order.getId());
        payload.put("orderNumber", order.getOrderNumber());
        payload.put("overallStatus", order.getOverallStatus());
        payload.put("updatedAt", order.getUpdatedAt() != null ? order.getUpdatedAt().toString() : LocalDateTime.now().toString());
        webSocketService.sendToRole("ROLE_ADMIN", "orders:update", payload);
        webSocketService.sendToRole("ROLE_SALES_AGENT", "orders:update", payload);
        if (hasText(order.getCustomerId())) {
            webSocketService.sendToUser(order.getCustomerId(), "orders:update", payload);
        }
        if (order.getSellerFulfillments() != null) {
            for (Order.SellerFulfillment sf : order.getSellerFulfillments()) {
                if (sf != null && hasText(sf.getSellerId())) {
                    webSocketService.sendToUser(sf.getSellerId(), "orders:update", payload);
                }
            }
        }
    }

    private boolean hasText(String val) {
        return val != null && !val.trim().isEmpty();
    }
}

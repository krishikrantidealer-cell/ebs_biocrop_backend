package com.ebs.biocrop.service;

import com.ebs.biocrop.dto.response.ShiprocketOrderResult;
import com.ebs.biocrop.dto.response.ShiprocketServiceabilityResponse;
import com.ebs.biocrop.entity.Order;
import java.util.List;

/**
 * Service for Shiprocket logistics, order dispatching, AWB allocation, and tracking.
 */
public interface ShiprocketService {

    /**
     * Checks if a destination postal pincode is serviceable by Shiprocket couriers.
     */
    ShiprocketServiceabilityResponse checkServiceability(String deliveryPincode, double weightKg, boolean isCod);

    /**
     * Creates a new adhoc order in Shiprocket ("New" tab) WITHOUT assigning AWB / courier.
     */
    ShiprocketOrderResult createNewOrder(Order order);

    /**
     * Assigns courier & AWB for an existing Shiprocket shipment ID (moves order to "Ready to Ship").
     */
    ShiprocketOrderResult assignAwbForShipment(long shipmentId, long shiprocketOrderId);

    /**
     * Generates a downloadable Shiprocket shipping label PDF URL for a shipment ID.
     */
    String generateLabel(long shipmentId);

    /**
     * Creates an adhoc fulfillment order and shipment in Shiprocket, then allocates courier & AWB.
     */
    ShiprocketOrderResult createOrderAndShipment(Order order);

    /**
     * Creates an adhoc fulfillment shipment in Shiprocket for a specific seller fulfillment group,
     * allocating courier & AWB, embedded into the unified order's sellerFulfillments[].shipments[].
     */
    ShiprocketOrderResult createFulfillmentShipment(Order order, String fulfillmentId);

    /** Creates one package containing exactly the selected fulfillment item IDs. */
    ShiprocketOrderResult createFulfillmentShipment(Order order, String fulfillmentId, List<String> itemOrderIds);

    ShiprocketOrderResult createFulfillmentShipment(Order order, String fulfillmentId, List<String> itemOrderIds,
                                                     Order.Shipment packageDetails);

    /**
     * Retrieves tracking activities for a given AWB or order.
     */
    String trackShipment(String awbCode);

    /**
     * Retrieves tracking activities, AWB, courier, tracking URL, and ETD by Shiprocket shipment ID.
     */
    String trackByShipmentId(String shipmentId);

    /**
     * Fetches Shiprocket order details (GET /orders/show/{shiprocketOrderId}) to check order-level status (e.g. CANCELED).
     */
    String getOrderDetails(long shiprocketOrderId);

    /**
     * Cancels an order in Shiprocket by its Shiprocket order ID (POST /orders/cancel).
     */
    boolean cancelOrder(long shiprocketOrderId);

    /**
     * Returns true if Shiprocket credentials are fully configured.
     */
    boolean isConfigured();
}

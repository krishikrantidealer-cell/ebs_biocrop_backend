package com.ebs.biocrop;

import com.ebs.biocrop.entity.Category;
import com.ebs.biocrop.entity.Order;
import com.ebs.biocrop.entity.OrderItem;
import com.ebs.biocrop.entity.OrderPaymentDetails;
import com.ebs.biocrop.entity.Product;
import com.ebs.biocrop.exception.AppException;
import com.ebs.biocrop.repository.OrderRepository;
import com.ebs.biocrop.service.RedisJsonCache;
import com.ebs.biocrop.service.ShiprocketOrderService;
import com.ebs.biocrop.service.ShiprocketService;
import com.ebs.biocrop.service.impl.OrderLifecycleServiceImpl;
import com.ebs.biocrop.websocket.WebSocketService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class AuditSecurityAndConcurrencyFixesTest {

    @Test
    void recordPaymentRefunded_isIdempotentForSameRefundId() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        WebSocketService ws = mock(WebSocketService.class);
        RedisJsonCache cache = mock(RedisJsonCache.class);

        OrderLifecycleServiceImpl service = new OrderLifecycleServiceImpl(
                orderRepo, mongoTemplate, cache, ws);

        Order order = new Order();
        order.setId("ord-1");
        order.setCustomerId("cust-1");
        OrderPaymentDetails payment = new OrderPaymentDetails();
        payment.setAmountPaid(new BigDecimal("500.00"));
        order.setPayment(payment);
        Order.FinancialSummary summary = new Order.FinancialSummary();
        summary.setRefundedTotal(BigDecimal.ZERO);
        order.setFinancialSummary(summary);

        when(orderRepo.findById("ord-1")).thenReturn(Optional.of(order));
        when(orderRepo.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        Order first = service.recordPaymentRefunded("ord-1", "rfnd_123", new BigDecimal("200.00"), "Webhook");
        Order second = service.recordPaymentRefunded("ord-1", "rfnd_123", new BigDecimal("200.00"), "Webhook replay");

        assertThat(first.getPayment().getRefunds()).hasSize(1);
        assertThat(second.getPayment().getRefunds()).hasSize(1);
        assertThat(second.getFinancialSummary().getRefundedTotal()).isEqualByComparingTo("200.00");
        verify(orderRepo, times(1)).save(any(Order.class));
    }

    @Test
    void bookShipmentAndAssignAwb_rejectsCrossSellerFulfillmentIdor() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        ShiprocketService srService = mock(ShiprocketService.class);
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        WebSocketService ws = mock(WebSocketService.class);

        when(srService.isConfigured()).thenReturn(true);
        ShiprocketOrderService service = new ShiprocketOrderService(
                srService, orderRepo, mongoTemplate, new ObjectMapper(), ws);

        Order order = new Order();
        order.setId("ord-multi");
        order.setOverallStatus("CONFIRMED");
        Order.SellerFulfillment sfA = new Order.SellerFulfillment();
        sfA.setId("ful-a");
        sfA.setSellerId("seller-a");
        Order.SellerFulfillment sfB = new Order.SellerFulfillment();
        sfB.setId("ful-b");
        sfB.setSellerId("seller-b");
        order.setSellerFulfillments(new ArrayList<>(List.of(sfA, sfB)));

        when(orderRepo.findById("ord-multi")).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.bookShipmentAndAssignAwb("seller-b", "ord-multi", "ful-a"))
                .isInstanceOf(AppException.class)
                .hasMessageContaining("permission");
        verify(srService, never()).createOrderAndShipment(any());
        verify(srService, never()).assignAwbForShipment(anyLong(), anyLong());
    }

    @Test
    void restockRtoOrder_doesNotIncrementStockWhenOptimisticLockFails() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        ShiprocketService srService = mock(ShiprocketService.class);
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        WebSocketService ws = mock(WebSocketService.class);

        ShiprocketOrderService service = new ShiprocketOrderService(
                srService, orderRepo, mongoTemplate, new ObjectMapper(), ws);

        Order order = new Order();
        order.setId("ord-rto");
        OrderItem item = new OrderItem();
        item.setProductId("prod-1");
        item.setVariantId("var-1");
        item.setQuantity(3);
        order.setItems(List.of(item));

        when(orderRepo.findById("ord-rto")).thenReturn(Optional.of(order));
        when(orderRepo.save(any(Order.class))).thenThrow(new OptimisticLockingFailureException("Concurrent RTO restock"));

        assertThatThrownBy(() -> service.restockRtoOrder("admin-1", "ord-rto"))
                .isInstanceOf(OptimisticLockingFailureException.class);
        verify(mongoTemplate, never()).updateFirst(any(Query.class), any(Update.class), eq(Product.class));
    }

    @Test
    void categoryEntity_hasOptimisticLockingVersionField() throws NoSuchFieldException {
        Field versionField = Category.class.getDeclaredField("version");
        assertThat(versionField.isAnnotationPresent(Version.class)).isTrue();
    }
}

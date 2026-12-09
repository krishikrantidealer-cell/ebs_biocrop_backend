package com.ebs.biocrop.service;

import com.ebs.biocrop.entity.Order;
import com.ebs.biocrop.entity.OrderAttribution;
import com.ebs.biocrop.entity.TouchPoint;
import com.ebs.biocrop.repository.OrderAttributionRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

@Service
public class MarketingExportService {

    private static final DateTimeFormatter IST_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(AttributionEnrichmentService.IST_ZONE);

    private final MarketingAnalyticsService analyticsService;
    private final OrderAttributionRepository orderAttributionRepository;

    public MarketingExportService(
            MarketingAnalyticsService analyticsService,
            OrderAttributionRepository orderAttributionRepository) {
        this.analyticsService = analyticsService;
        this.orderAttributionRepository = orderAttributionRepository;
    }

    public String exportOrdersCsv(
            LocalDate fromDate,
            LocalDate toDate,
            String channelFilter,
            String campaignFilter,
            boolean includeIp) {
        List<Order> orders = analyticsService.findOrdersInRange(
                fromDate.atStartOfDay(), toDate.plusDays(1).atStartOfDay());

        StringBuilder sb = new StringBuilder();
        sb.append("order_number,order_at_ist,order_status,payment_status,delivery_status,order_value,state,pincode,")
          .append("channel,days_to_convert,device_type,in_app_browser,")
          .append("ft_channel,ft_utm_source,ft_utm_medium,ft_utm_campaign,ft_utm_term,ft_utm_content,ft_utm_id,")
          .append("ft_fbclid,ft_gclid,ft_srsltid,ft_referrer,ft_landing_page_url,")
          .append("lt_channel,lt_utm_source,lt_utm_medium,lt_utm_campaign,lt_utm_term,lt_utm_content,lt_utm_id,")
          .append("lt_fbclid,lt_gclid,lt_srsltid,lt_referrer,lt_landing_page_url");
        if (includeIp) {
            sb.append(",ip_address");
        }
        sb.append('\n');

        for (Order o : orders) {
            OrderAttribution oa = orderAttributionRepository.findByOrderId(o.getId()).orElse(null);
            String channel = oa != null ? nvl(oa.getChannel())
                    : (o.getAttributionSummary() != null ? nvl(o.getAttributionSummary().getChannel()) : "Unattributed");
            if (channelFilter != null && !channelFilter.isBlank() && !"ALL".equalsIgnoreCase(channelFilter)
                    && !channel.equalsIgnoreCase(channelFilter.trim())) {
                continue;
            }
            TouchPoint ft = oa != null ? oa.getFirstTouch() : null;
            TouchPoint lt = oa != null ? oa.getLastTouch() : null;
            String camp = lt != null ? nvl(lt.getUtmCampaign())
                    : (o.getAttributionSummary() != null ? nvl(o.getAttributionSummary().getUtmCampaign()) : "");
            if (campaignFilter != null && !campaignFilter.isBlank()
                    && !camp.toLowerCase().contains(campaignFilter.trim().toLowerCase())) {
                continue;
            }

            String payStatus = o.getPayment() != null ? nvl(o.getPayment().getStatus()) : "";
            String delStatus = nvl(o.getOverallStatus());
            String value = o.getFinancialSummary() != null && o.getFinancialSummary().getCurrentOrderTotal() != null
                    ? o.getFinancialSummary().getCurrentOrderTotal().toPlainString() : "0";
            String state = o.getShippingAddress() != null ? nvl(o.getShippingAddress().getState()) : "";
            String pincode = o.getShippingAddress() != null ? nvl(o.getShippingAddress().getPincode()) : "";
            String orderAt = o.getPlacedAt() != null
                    ? IST_FMT.format(o.getPlacedAt().atZone(AttributionEnrichmentService.IST_ZONE).toInstant())
                    : "";

            sb.append(csv(o.getOrderNumber())).append(',')
              .append(csv(orderAt)).append(',')
              .append(csv(delStatus)).append(',')
              .append(csv(payStatus)).append(',')
              .append(csv(delStatus)).append(',')
              .append(csv(value)).append(',')
              .append(csv(state)).append(',')
              .append(csv(pincode)).append(',')
              .append(csv(channel)).append(',')
              .append(oa != null && oa.getDaysToConvert() != null ? oa.getDaysToConvert() : 0).append(',')
              .append(csv(oa != null ? nvl(oa.getDeviceType()) : "")).append(',')
              .append(csv(oa != null ? nvl(oa.getInAppBrowser()) : "")).append(',');

            appendTouch(sb, ft);
            sb.append(',');
            appendTouch(sb, lt);
            if (includeIp) {
                sb.append(',').append(csv(oa != null ? nvl(oa.getIpAddress()) : ""));
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    public String exportChannelsCsv(LocalDate fromDate, LocalDate toDate) {
        List<Map<String, Object>> rows = analyticsService.getChannelPerformance(fromDate, toDate);
        StringBuilder sb = new StringBuilder();
        sb.append("channel,visitors,customers,leads,orders,paid_orders,delivered_orders,cancelled_orders,rto_orders,")
          .append("created_order_value,paid_order_value,delivered_revenue,cancelled_value,rto_value,aov,conversion_rate,avg_days_to_convert\n");
        for (Map<String, Object> r : rows) {
            sb.append(csv(str(r.get("channel")))).append(',')
              .append(num(r.get("visitors"))).append(',')
              .append(num(r.get("customers"))).append(',')
              .append(num(r.get("leads"))).append(',')
              .append(num(r.get("orders"))).append(',')
              .append(num(r.get("paidOrders"))).append(',')
              .append(num(r.get("deliveredOrders"))).append(',')
              .append(num(r.get("cancelledOrders"))).append(',')
              .append(num(r.get("rtoOrders"))).append(',')
              .append(num(r.get("createdOrderValue"))).append(',')
              .append(num(r.get("paidOrderValue"))).append(',')
              .append(num(r.get("deliveredRevenue"))).append(',')
              .append(num(r.get("cancelledValue"))).append(',')
              .append(num(r.get("rtoValue"))).append(',')
              .append(num(r.get("aov"))).append(',')
              .append(num(r.get("conversionRate"))).append(',')
              .append(num(r.get("avgDaysToConvert"))).append('\n');
        }
        return sb.toString();
    }

    public String exportCampaignsCsv(LocalDate fromDate, LocalDate toDate, String channel, String query) {
        List<Map<String, Object>> rows = analyticsService.getCampaignPerformance(fromDate, toDate, channel, query);
        StringBuilder sb = new StringBuilder();
        sb.append("channel,utm_campaign,utm_source,utm_medium,utm_id,visitors,leads,orders,paid_orders,delivered_orders,")
          .append("created_order_value,delivered_revenue,aov,conversion_rate\n");
        for (Map<String, Object> r : rows) {
            sb.append(csv(str(r.get("channel")))).append(',')
              .append(csv(str(r.get("utmCampaign")))).append(',')
              .append(csv(str(r.get("utmSource")))).append(',')
              .append(csv(str(r.get("utmMedium")))).append(',')
              .append(csv(str(r.get("utmId")))).append(',')
              .append(num(r.get("visitors"))).append(',')
              .append(num(r.get("leads"))).append(',')
              .append(num(r.get("orders"))).append(',')
              .append(num(r.get("paidOrders"))).append(',')
              .append(num(r.get("deliveredOrders"))).append(',')
              .append(num(r.get("createdOrderValue"))).append(',')
              .append(num(r.get("deliveredRevenue"))).append(',')
              .append(num(r.get("aov"))).append(',')
              .append(num(r.get("conversionRate"))).append('\n');
        }
        return sb.toString();
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static String num(Object o) {
        return o == null ? "0" : String.valueOf(o);
    }

    private void appendTouch(StringBuilder sb, TouchPoint tp) {
        if (tp == null) {
            sb.append(",,,,,,,,,,,");
            return;
        }
        sb.append(csv(nvl(tp.getChannel()))).append(',')
          .append(csv(nvl(tp.getUtmSource()))).append(',')
          .append(csv(nvl(tp.getUtmMedium()))).append(',')
          .append(csv(nvl(tp.getUtmCampaign()))).append(',')
          .append(csv(nvl(tp.getUtmTerm()))).append(',')
          .append(csv(nvl(tp.getUtmContent()))).append(',')
          .append(csv(nvl(tp.getUtmId()))).append(',')
          .append(csv(nvl(tp.getFbclid()))).append(',')
          .append(csv(nvl(tp.getGclid()))).append(',')
          .append(csv(nvl(tp.getSrsltid()))).append(',')
          .append(csv(nvl(tp.getReferrer()))).append(',')
          .append(csv(nvl(tp.getLandingPageUrl())));
    }

    private static String nvl(String s) {
        return s == null ? "" : s;
    }

    private static String csv(String s) {
        if (s == null) return "";
        String escaped = s.replace("\"", "\"\"");
        return "\"" + escaped + "\"";
    }
}

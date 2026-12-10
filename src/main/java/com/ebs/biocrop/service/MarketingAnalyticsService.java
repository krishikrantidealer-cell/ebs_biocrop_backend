package com.ebs.biocrop.service;

import com.ebs.biocrop.entity.*;
import com.ebs.biocrop.entity.enums.OrderStatus;
import com.ebs.biocrop.repository.*;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class MarketingAnalyticsService {

    private static final Set<String> RTO_STATUSES = Set.of(
            "RTO_INITIATED", "RTO_IN_TRANSIT",
            "RTO_DELIVERED", "RETURNED"
    );

    private final MongoTemplate mongoTemplate;
    private final OrderAttributionRepository orderAttributionRepository;
    private final LeadAttributionRepository leadAttributionRepository;

    public MarketingAnalyticsService(
            MongoTemplate mongoTemplate,
            OrderAttributionRepository orderAttributionRepository,
            LeadAttributionRepository leadAttributionRepository) {
        this.mongoTemplate = mongoTemplate;
        this.orderAttributionRepository = orderAttributionRepository;
        this.leadAttributionRepository = leadAttributionRepository;
    }

    public Map<String, Object> getOverview(LocalDate fromDate, LocalDate toDate) {
        return getOverview(fromDate, toDate, null, null, null, null, null, null);
    }

    public Map<String, Object> getOverview(
            LocalDate fromDate,
            LocalDate toDate,
            String channel,
            String orderStatus,
            String paymentStatus,
            String deviceType,
            String state,
            String pincode) {
        PeriodMetrics current = computePeriod(fromDate, toDate, channel, orderStatus, paymentStatus, deviceType, state, pincode);
        long spanDays = Math.max(1, ChronoUnit.DAYS.between(fromDate, toDate) + 1);
        LocalDate prevTo = fromDate.minusDays(1);
        LocalDate prevFrom = prevTo.minusDays(spanDays - 1);
        PeriodMetrics previous = computePeriod(prevFrom, prevTo, channel, orderStatus, paymentStatus, deviceType, state, pincode);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("from", fromDate.toString());
        result.put("to", toDate.toString());
        result.put("previousFrom", prevFrom.toString());
        result.put("previousTo", prevTo.toString());
        result.put("current", current.toMap());
        result.put("previous", previous.toMap());
        return result;
    }

    public Map<String, Object> getDailyTrends(
            LocalDate fromDate,
            LocalDate toDate,
            String channel,
            String orderStatus,
            String paymentStatus,
            String deviceType,
            String state,
            String pincode) {
        Instant fromInst = fromDate.atStartOfDay(AttributionEnrichmentService.IST_ZONE).toInstant();
        Instant toInst = toDate.plusDays(1).atStartOfDay(AttributionEnrichmentService.IST_ZONE).toInstant();
        LocalDateTime fromLdt = fromDate.atStartOfDay();
        LocalDateTime toLdt = toDate.plusDays(1).atStartOfDay();

        List<Order> orders = findOrdersInRange(fromLdt, toLdt);
        List<MarketingSession> sessions = findSessionsInRange(fromInst, toInst);
        Map<String, OrderAttribution> attrByOrderId = loadAttributionsForOrders(orders);

        long filteredVisitors = 0;
        for (MarketingSession s : sessions) {
            if (matchesSessionFilters(s, channel, deviceType)) filteredVisitors++;
        }

        Map<String, double[]> dailyStats = new LinkedHashMap<>();
        LocalDate cursor = fromDate;
        while (!cursor.isAfter(toDate)) {
            dailyStats.put(cursor.toString(), new double[7]); // orders, paid, delivered, cancelled, rto, revenue, paidValue
            cursor = cursor.plusDays(1);
        }

        Map<String, double[]> touchCompare = new LinkedHashMap<>(); // [ftOrders, ftRev, ltOrders, ltRev]
        long totalOrders = 0;
        long totalPaid = 0;
        long totalDelivered = 0;

        for (Order o : orders) {
            OrderAttribution oa = attrByOrderId.get(o.getId());
            if (!matchesOrderFilters(o, oa, channel, orderStatus, paymentStatus, deviceType, state, pincode)) {
                continue;
            }
            totalOrders++;
            boolean paid = isPaid(o);
            String upperStatus = o.getOverallStatus() == null ? "" : o.getOverallStatus().toUpperCase(Locale.ROOT);
            boolean delivered = "DELIVERED".equals(upperStatus);
            boolean cancelled = "CANCELLED".equals(upperStatus);
            boolean rto = RTO_STATUSES.contains(upperStatus);
            double total = orderTotal(o);
            double paidAmt = paid ? amountPaid(o) : 0.0;
            if (paid) totalPaid++;
            if (delivered) totalDelivered++;

            LocalDateTime dt = o.getPlacedAt() != null ? o.getPlacedAt() : o.getCreatedAt();
            if (dt != null) {
                String dayKey = dt.toLocalDate().toString();
                double[] d = dailyStats.get(dayKey);
                if (d != null) {
                    d[0] += 1;
                    if (paid) d[1] += 1;
                    if (delivered) d[2] += 1;
                    if (cancelled) d[3] += 1;
                    if (rto) d[4] += 1;
                    if (delivered && paid) d[5] += total;
                    if (paid) d[6] += paidAmt;
                }
            }

            AttributionSummary sum = o.getAttributionSummary();
            String ltCh = oa != null ? nonEmpty(oa.getChannel(), "Unattributed")
                    : (sum != null ? nonEmpty(sum.getChannel(), "Unattributed") : "Unattributed");
            String ftCh = oa != null && oa.getFirstTouch() != null
                    ? nonEmpty(oa.getFirstTouch().getChannel(), ltCh)
                    : (sum != null ? nonEmpty(sum.getFirstTouchChannel(), ltCh) : ltCh);
            double rev = (delivered && paid) ? total : 0.0;

            double[] ftArr = touchCompare.computeIfAbsent(ftCh, k -> new double[4]);
            ftArr[0] += 1;
            ftArr[1] += rev;

            double[] ltArr = touchCompare.computeIfAbsent(ltCh, k -> new double[4]);
            ltArr[2] += 1;
            ltArr[3] += rev;
        }

        List<Map<String, Object>> dailyList = new ArrayList<>(dailyStats.size());
        for (Map.Entry<String, double[]> e : dailyStats.entrySet()) {
            double[] d = e.getValue();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("date", e.getKey());
            row.put("orders", (long) d[0]);
            row.put("paidOrders", (long) d[1]);
            row.put("deliveredOrders", (long) d[2]);
            row.put("cancelledOrders", (long) d[3]);
            row.put("rtoOrders", (long) d[4]);
            row.put("revenue", Math.round(d[5] * 100.0) / 100.0);
            row.put("paidValue", Math.round(d[6] * 100.0) / 100.0);
            dailyList.add(row);
        }

        List<Map<String, Object>> touchList = new ArrayList<>(touchCompare.size());
        for (Map.Entry<String, double[]> e : touchCompare.entrySet()) {
            double[] v = e.getValue();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("channel", e.getKey());
            row.put("firstTouchOrders", (long) v[0]);
            row.put("firstTouchRevenue", Math.round(v[1] * 100.0) / 100.0);
            row.put("lastTouchOrders", (long) v[2]);
            row.put("lastTouchRevenue", Math.round(v[3] * 100.0) / 100.0);
            touchList.add(row);
        }
        touchList.sort((a, b) -> Long.compare(
                ((Number) b.get("lastTouchOrders")).longValue() + ((Number) b.get("firstTouchOrders")).longValue(),
                ((Number) a.get("lastTouchOrders")).longValue() + ((Number) a.get("firstTouchOrders")).longValue()));

        Map<String, Object> funnel = new LinkedHashMap<>();
        funnel.put("visitors", filteredVisitors);
        funnel.put("orders", totalOrders);
        funnel.put("paidOrders", totalPaid);
        funnel.put("deliveredOrders", totalDelivered);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("daily", dailyList);
        out.put("firstVsLastTouch", touchList);
        out.put("funnel", funnel);
        return out;
    }

    public List<Map<String, Object>> getChannelPerformance(LocalDate fromDate, LocalDate toDate) {
        Instant fromInst = fromDate.atStartOfDay(AttributionEnrichmentService.IST_ZONE).toInstant();
        Instant toInst = toDate.plusDays(1).atStartOfDay(AttributionEnrichmentService.IST_ZONE).toInstant();
        LocalDateTime fromLdt = fromDate.atStartOfDay();
        LocalDateTime toLdt = toDate.plusDays(1).atStartOfDay();

        List<Order> orders = findOrdersInRange(fromLdt, toLdt);
        List<MarketingSession> sessions = findSessionsInRange(fromInst, toInst);
        List<LeadAttribution> leads = findLeadsInRange(fromInst, toInst);
        Map<String, OrderAttribution> attrByOrderId = loadAttributionsForOrders(orders);

        Map<String, ChannelAcc> map = new LinkedHashMap<>();
        for (MarketingSession s : sessions) {
            String ch = nonEmpty(s.getChannel(), "Direct");
            map.computeIfAbsent(ch, ChannelAcc::new).visitors++;
        }
        for (LeadAttribution l : leads) {
            if ("PARTNER_LEAD".equals(l.getLeadType()) || "BULK_ENQUIRY".equals(l.getLeadType())) {
                String ch = nonEmpty(l.getChannel(), "Direct");
                map.computeIfAbsent(ch, ChannelAcc::new).leads++;
            }
        }
        for (Order o : orders) {
            OrderAttribution oa = attrByOrderId.get(o.getId());
            String ch = oa != null ? nonEmpty(oa.getChannel(), "Unattributed")
                    : ((o.getAttributionSummary() != null && o.getAttributionSummary().getChannel() != null)
                            ? o.getAttributionSummary().getChannel()
                            : "Unattributed");
            ChannelAcc acc = map.computeIfAbsent(ch, ChannelAcc::new);
            acc.orders++;
            if (o.getCustomerId() != null) acc.customerIds.add(o.getCustomerId());
            if (o.getAttributionSummary() != null && o.getAttributionSummary().getDaysToConvert() != null) {
                acc.totalDaysToConvert += o.getAttributionSummary().getDaysToConvert();
                acc.daysSamples++;
            }
            double total = orderTotal(o);
            acc.createdOrderValue += total;
            boolean paid = isPaid(o);
            boolean delivered = "DELIVERED".equalsIgnoreCase(o.getOverallStatus());
            if (paid) {
                acc.paidOrders++;
                acc.paidOrderValue += amountPaid(o);
            }
            if (delivered) {
                acc.deliveredOrders++;
                if (paid) acc.deliveredRevenue += total;
            }
            String upperStatus = o.getOverallStatus() == null ? "" : o.getOverallStatus().toUpperCase(Locale.ROOT);
            if ("CANCELLED".equals(upperStatus)) {
                acc.cancelledOrders++;
                acc.cancelledValue += total;
            } else if (RTO_STATUSES.contains(upperStatus)) {
                acc.rtoOrders++;
                acc.rtoValue += total;
            }
        }

        List<Map<String, Object>> out = new ArrayList<>();
        for (ChannelAcc acc : map.values()) {
            out.add(acc.toMap());
        }
        out.sort((a, b) -> {
            int cmp = Double.compare(
                    ((Number) b.get("deliveredRevenue")).doubleValue(),
                    ((Number) a.get("deliveredRevenue")).doubleValue());
            if (cmp != 0) return cmp;
            cmp = Double.compare(
                    ((Number) b.get("paidOrderValue")).doubleValue(),
                    ((Number) a.get("paidOrderValue")).doubleValue());
            if (cmp != 0) return cmp;
            return Long.compare(
                    ((Number) b.get("orders")).longValue(),
                    ((Number) a.get("orders")).longValue());
        });
        return out;
    }

    public List<Map<String, Object>> getCampaignPerformance(
            LocalDate fromDate, LocalDate toDate, String channelFilter, String query) {
        Instant fromInst = fromDate.atStartOfDay(AttributionEnrichmentService.IST_ZONE).toInstant();
        Instant toInst = toDate.plusDays(1).atStartOfDay(AttributionEnrichmentService.IST_ZONE).toInstant();
        LocalDateTime fromLdt = fromDate.atStartOfDay();
        LocalDateTime toLdt = toDate.plusDays(1).atStartOfDay();

        List<Order> orders = findOrdersInRange(fromLdt, toLdt);
        List<MarketingSession> sessions = findSessionsInRange(fromInst, toInst);
        List<LeadAttribution> leads = findLeadsInRange(fromInst, toInst);

        Map<String, CampaignAcc> map = new LinkedHashMap<>();

        for (MarketingSession s : sessions) {
            if (!matchesChannel(s.getChannel(), channelFilter)) continue;
            if (s.getUtmCampaign() == null || s.getUtmCampaign().isBlank()) continue;
            String key = campaignKey(s.getUtmCampaign(), s.getUtmSource(), s.getUtmMedium(), s.getUtmId());
            CampaignAcc acc = map.computeIfAbsent(key, k -> new CampaignAcc(
                    s.getUtmCampaign(), s.getUtmSource(), s.getUtmMedium(), s.getUtmId(), nonEmpty(s.getChannel(), "Direct")));
            acc.visitors++;
        }

        for (LeadAttribution l : leads) {
            if (!"PARTNER_LEAD".equals(l.getLeadType()) && !"BULK_ENQUIRY".equals(l.getLeadType())) continue;
            TouchPoint tp = l.getLastTouch() != null ? l.getLastTouch() : l.getFirstTouch();
            if (tp == null || tp.getUtmCampaign() == null || tp.getUtmCampaign().isBlank()) continue;
            if (!matchesChannel(l.getChannel(), channelFilter)) continue;
            String key = campaignKey(tp.getUtmCampaign(), tp.getUtmSource(), tp.getUtmMedium(), tp.getUtmId());
            CampaignAcc acc = map.computeIfAbsent(key, k -> new CampaignAcc(
                    tp.getUtmCampaign(), tp.getUtmSource(), tp.getUtmMedium(), tp.getUtmId(), nonEmpty(l.getChannel(), "Direct")));
            acc.leads++;
        }

        for (Order o : orders) {
            AttributionSummary s = o.getAttributionSummary();
            if (s == null || s.getUtmCampaign() == null || s.getUtmCampaign().isBlank()) continue;
            if (!matchesChannel(s.getChannel(), channelFilter)) continue;
            String key = campaignKey(s.getUtmCampaign(), s.getUtmSource(), s.getUtmMedium(), s.getUtmId());
            CampaignAcc acc = map.computeIfAbsent(key, k -> new CampaignAcc(
                    s.getUtmCampaign(), s.getUtmSource(), s.getUtmMedium(), s.getUtmId(), nonEmpty(s.getChannel(), "Direct")));
            acc.orders++;
            double total = orderTotal(o);
            acc.createdOrderValue += total;
            boolean paid = isPaid(o);
            if (paid) {
                acc.paidOrders++;
            }
            if ("DELIVERED".equalsIgnoreCase(o.getOverallStatus())) {
                acc.deliveredOrders++;
                if (paid) acc.deliveredRevenue += total;
            }
            String upperStatus = o.getOverallStatus() == null ? "" : o.getOverallStatus().toUpperCase(Locale.ROOT);
            if ("CANCELLED".equals(upperStatus)) {
                acc.cancelledOrders++;
            } else if (RTO_STATUSES.contains(upperStatus)) {
                acc.rtoOrders++;
            }
        }

        String qLower = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<Map<String, Object>> out = new ArrayList<>();
        for (CampaignAcc acc : map.values()) {
            if (!qLower.isEmpty()) {
                String hay = (acc.utmCampaign + " " + acc.utmSource + " " + acc.utmMedium + " " + acc.utmId).toLowerCase(Locale.ROOT);
                if (!hay.contains(qLower)) continue;
            }
            out.add(acc.toMap());
        }
        out.sort((a, b) -> {
            int cmp = Double.compare(
                    ((Number) b.get("deliveredRevenue")).doubleValue(),
                    ((Number) a.get("deliveredRevenue")).doubleValue());
            if (cmp != 0) return cmp;
            cmp = Double.compare(
                    ((Number) b.get("paidOrderValue")).doubleValue(),
                    ((Number) a.get("paidOrderValue")).doubleValue());
            if (cmp != 0) return cmp;
            return Long.compare(
                    ((Number) b.get("orders")).longValue(),
                    ((Number) a.get("orders")).longValue());
        });
        return out;
    }

    public List<Map<String, Object>> getLandingPages(LocalDate fromDate, LocalDate toDate, String channelFilter) {
        Instant fromInst = fromDate.atStartOfDay(AttributionEnrichmentService.IST_ZONE).toInstant();
        Instant toInst = toDate.plusDays(1).atStartOfDay(AttributionEnrichmentService.IST_ZONE).toInstant();
        LocalDateTime fromLdt = fromDate.atStartOfDay();
        LocalDateTime toLdt = toDate.plusDays(1).atStartOfDay();

        List<MarketingSession> sessions = findSessionsInRange(fromInst, toInst);
        List<LeadAttribution> leads = findLeadsInRange(fromInst, toInst);
        List<OrderAttribution> attrs = mongoTemplate.find(
                Query.query(Criteria.where("orderAt").gte(fromInst).lt(toInst)), OrderAttribution.class);

        Map<String, Order> orderById = new HashMap<>();
        for (Order o : findOrdersInRange(fromLdt, toLdt)) {
            orderById.put(o.getId(), o);
        }

        Map<String, LandingAcc> map = new LinkedHashMap<>();
        for (MarketingSession s : sessions) {
            if (!matchesChannel(s.getChannel(), channelFilter)) continue;
            String url = cleanUrl(s.getLandingPageUrl());
            if (url.isEmpty()) continue;
            LandingAcc acc = map.computeIfAbsent(url, u -> new LandingAcc(u, nonEmpty(s.getChannel(), "Direct"), nonEmpty(s.getUtmCampaign(), "")));
            acc.visitors++;
        }
        for (LeadAttribution l : leads) {
            if (!"PARTNER_LEAD".equals(l.getLeadType()) && !"BULK_ENQUIRY".equals(l.getLeadType())) continue;
            if (!matchesChannel(l.getChannel(), channelFilter)) continue;
            TouchPoint tp = l.getLastTouch() != null ? l.getLastTouch() : l.getFirstTouch();
            String url = tp != null ? cleanUrl(tp.getLandingPageUrl()) : "";
            if (url.isEmpty()) continue;
            LandingAcc acc = map.computeIfAbsent(url, u -> new LandingAcc(u, nonEmpty(l.getChannel(), "Direct"), nonEmpty(tp != null ? tp.getUtmCampaign() : null, "")));
            acc.leads++;
        }
        for (OrderAttribution oa : attrs) {
            if (!matchesChannel(oa.getChannel(), channelFilter)) continue;
            TouchPoint tp = oa.getLastTouch() != null ? oa.getLastTouch() : oa.getFirstTouch();
            String url = tp != null ? cleanUrl(tp.getLandingPageUrl()) : "";
            if (url.isEmpty()) continue;
            LandingAcc acc = map.computeIfAbsent(url, u -> new LandingAcc(u, nonEmpty(oa.getChannel(), "Direct"), nonEmpty(tp != null ? tp.getUtmCampaign() : null, "")));
            acc.orders++;
            Order o = orderById.get(oa.getOrderId());
            if (o != null && "DELIVERED".equalsIgnoreCase(o.getOverallStatus()) && isPaid(o)) {
                acc.deliveredOrders++;
                acc.deliveredRevenue += orderTotal(o);
            }
        }

        List<Map<String, Object>> out = new ArrayList<>();
        for (LandingAcc acc : map.values()) {
            out.add(acc.toMap());
        }
        out.sort((a, b) -> {
            double revB = b.get("deliveredRevenue") instanceof Number n ? n.doubleValue() : 0.0;
            double revA = a.get("deliveredRevenue") instanceof Number n ? n.doubleValue() : 0.0;
            int cmp = Double.compare(revB, revA);
            if (cmp != 0) return cmp;
            long ordB = b.get("orders") instanceof Number n ? n.longValue() : 0L;
            long ordA = a.get("orders") instanceof Number n ? n.longValue() : 0L;
            cmp = Long.compare(ordB, ordA);
            if (cmp != 0) return cmp;
            long visB = b.get("visitors") instanceof Number n ? n.longValue() : 0L;
            long visA = a.get("visitors") instanceof Number n ? n.longValue() : 0L;
            return Long.compare(visB, visA);
        });
        return out;
    }

    public Map<String, Object> getAttributedOrders(
            LocalDate fromDate,
            LocalDate toDate,
            String channelFilter,
            String campaignFilter,
            String query,
            int page,
            int size) {
        return getAttributedOrders(fromDate, toDate, channelFilter, campaignFilter, null, null, null, null, null, query, page, size);
    }

    public Map<String, Object> getAttributedOrders(
            LocalDate fromDate,
            LocalDate toDate,
            String channelFilter,
            String campaignFilter,
            String orderStatusFilter,
            String paymentStatusFilter,
            String deviceTypeFilter,
            String stateFilter,
            String pincodeFilter,
            String query,
            int page,
            int size) {
        LocalDateTime fromLdt = fromDate.atStartOfDay();
        LocalDateTime toLdt = toDate.plusDays(1).atStartOfDay();
        List<Order> orders = findOrdersInRange(fromLdt, toLdt);
        orders.sort((a, b) -> {
            LocalDateTime pa = a.getPlacedAt() != null ? a.getPlacedAt() : a.getCreatedAt();
            LocalDateTime pb = b.getPlacedAt() != null ? b.getPlacedAt() : b.getCreatedAt();
            if (pa == null && pb == null) return 0;
            if (pa == null) return 1;
            if (pb == null) return -1;
            return pb.compareTo(pa);
        });

        Map<String, OrderAttribution> attrByOrderId = loadAttributionsForOrders(orders);

        String qLower = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        String campLower = campaignFilter == null ? "" : campaignFilter.trim().toLowerCase(Locale.ROOT);
        List<Map<String, Object>> matched = new ArrayList<>();

        for (Order o : orders) {
            OrderAttribution oa = attrByOrderId.get(o.getId());
            if (!matchesOrderFilters(o, oa, channelFilter, orderStatusFilter, paymentStatusFilter, deviceTypeFilter, stateFilter, pincodeFilter)) {
                continue;
            }
            AttributionSummary sum = o.getAttributionSummary();

            String channel = oa != null ? nonEmpty(oa.getChannel(), "Unattributed")
                    : (sum != null ? nonEmpty(sum.getChannel(), "Unattributed") : "Unattributed");

            String firstTouchChannel = oa != null && oa.getFirstTouch() != null
                    ? nonEmpty(oa.getFirstTouch().getChannel(), channel)
                    : (sum != null ? nonEmpty(sum.getFirstTouchChannel(), channel) : channel);
            String lastTouchChannel = oa != null && oa.getLastTouch() != null
                    ? nonEmpty(oa.getLastTouch().getChannel(), channel)
                    : channel;

            TouchPoint lt = oa != null ? oa.getLastTouch() : null;
            TouchPoint ft = oa != null ? oa.getFirstTouch() : null;
            String utmCampaign = lt != null && lt.getUtmCampaign() != null && !lt.getUtmCampaign().isBlank()
                    ? lt.getUtmCampaign()
                    : (ft != null && ft.getUtmCampaign() != null && !ft.getUtmCampaign().isBlank()
                            ? ft.getUtmCampaign()
                            : (sum != null ? nonEmpty(sum.getUtmCampaign(), "") : ""));
            String utmSource = lt != null && lt.getUtmSource() != null && !lt.getUtmSource().isBlank()
                    ? lt.getUtmSource()
                    : (sum != null ? nonEmpty(sum.getUtmSource(), "") : "");

            if (!campLower.isEmpty() && !utmCampaign.toLowerCase(Locale.ROOT).contains(campLower)) {
                continue;
            }

            String customerName = o.getCustomerSnapshot() != null ? nonEmpty(o.getCustomerSnapshot().getName(), "Customer") : "Customer";
            String orderNumber = nonEmpty(o.getOrderNumber(), o.getId());
            String state = oa != null && oa.getState() != null && !oa.getState().isBlank()
                    ? oa.getState()
                    : (o.getShippingAddress() != null ? nonEmpty(o.getShippingAddress().getState(), "") : "");
            String pincode = oa != null && oa.getPincode() != null && !oa.getPincode().isBlank()
                    ? oa.getPincode()
                    : (o.getShippingAddress() != null ? nonEmpty(o.getShippingAddress().getPincode(), "") : "");

            if (!qLower.isEmpty()) {
                String hay = (orderNumber + " " + customerName + " " + channel + " "
                        + utmCampaign + " " + utmSource + " " + state + " " + pincode)
                        .toLowerCase(Locale.ROOT);
                if (!hay.contains(qLower)) continue;
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("orderId", o.getId());
            row.put("orderNumber", orderNumber);
            row.put("customerName", customerName);
            row.put("placedAt", o.getPlacedAt() != null ? o.getPlacedAt().toString() : (o.getCreatedAt() != null ? o.getCreatedAt().toString() : null));
            row.put("orderValue", Math.round(orderTotal(o) * 100.0) / 100.0);
            row.put("orderStatus", nonEmpty(o.getOverallStatus(), "UNKNOWN"));
            row.put("paymentStatus", o.getPayment() != null ? nonEmpty(o.getPayment().getStatus(), "UNKNOWN") : "UNKNOWN");
            row.put("paid", isPaid(o));
            row.put("channel", channel);
            row.put("firstTouchChannel", firstTouchChannel);
            row.put("lastTouchChannel", lastTouchChannel);
            row.put("utmCampaign", utmCampaign);
            row.put("utmSource", utmSource);
            row.put("deviceType", oa != null ? nonEmpty(oa.getDeviceType(), "") : "");
            row.put("inAppBrowser", oa != null ? nonEmpty(oa.getInAppBrowser(), "") : "");
            row.put("daysToConvert", oa != null && oa.getDaysToConvert() != null
                    ? oa.getDaysToConvert()
                    : (sum != null && sum.getDaysToConvert() != null ? sum.getDaysToConvert() : 0));
            row.put("state", state);
            row.put("pincode", pincode);
            matched.add(row);
        }

        int safeSize = Math.max(1, Math.min(100, size));
        int safePage = Math.max(0, page);
        int total = matched.size();
        int fromIdx = Math.min(safePage * safeSize, total);
        int toIdx = Math.min(fromIdx + safeSize, total);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", matched.subList(fromIdx, toIdx));
        out.put("total", total);
        out.put("page", safePage);
        out.put("size", safeSize);
        return out;
    }

    public Map<String, Object> getOrderAttribution(String orderId, boolean includeIp) {
        OrderAttribution oa = orderAttributionRepository.findByOrderId(orderId).orElse(null);
        Order order = mongoTemplate.findById(orderId, Order.class);
        if (oa == null && order == null) return Map.of();

        Map<String, Object> dto = oa != null ? new LinkedHashMap<>(toAttributionDto(oa, includeIp)) : new LinkedHashMap<>();
        if (order != null) {
            dto.putIfAbsent("orderId", order.getId());
            dto.putIfAbsent("orderNumber", order.getOrderNumber());
            dto.put("orderStatus", nonEmpty(order.getOverallStatus(), "UNKNOWN"));
            dto.put("paymentStatus", order.getPayment() != null ? nonEmpty(order.getPayment().getStatus(), "UNKNOWN") : "UNKNOWN");
            dto.put("orderValue", Math.round(orderTotal(order) * 100.0) / 100.0);
            dto.put("customerName", order.getCustomerSnapshot() != null ? nonEmpty(order.getCustomerSnapshot().getName(), "Customer") : "Customer");
            dto.put("placedAt", order.getPlacedAt() != null ? order.getPlacedAt().toString() : null);
            if ((dto.get("state") == null || String.valueOf(dto.get("state")).isBlank()) && order.getShippingAddress() != null) {
                dto.put("state", order.getShippingAddress().getState());
            }
            if ((dto.get("pincode") == null || String.valueOf(dto.get("pincode")).isBlank()) && order.getShippingAddress() != null) {
                dto.put("pincode", order.getShippingAddress().getPincode());
            }
            if (oa == null && order.getAttributionSummary() != null) {
                AttributionSummary sum = order.getAttributionSummary();
                dto.put("channel", nonEmpty(sum.getChannel(), "Unattributed"));
                dto.put("daysToConvert", sum.getDaysToConvert());
                Map<String, Object> fallbackFt = new LinkedHashMap<>();
                fallbackFt.put("channel", sum.getFirstTouchChannel());
                dto.put("firstTouch", fallbackFt);
                Map<String, Object> fallbackLt = new LinkedHashMap<>();
                fallbackLt.put("channel", sum.getChannel());
                fallbackLt.put("utmSource", sum.getUtmSource());
                fallbackLt.put("utmMedium", sum.getUtmMedium());
                fallbackLt.put("utmCampaign", sum.getUtmCampaign());
                fallbackLt.put("utmId", sum.getUtmId());
                dto.put("lastTouch", fallbackLt);
            }
        }
        return dto;
    }

    public Map<String, Object> getLeadAttribution(String leadType, String leadId, boolean includeIp) {
        LeadAttribution la = leadAttributionRepository.findByLeadTypeAndLeadId(leadType, leadId).orElse(null);
        if (la == null) return Map.of();
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("channel", la.getChannel());
        dto.put("firstTouch", la.getFirstTouch());
        dto.put("lastTouch", la.getLastTouch());
        dto.put("deviceType", la.getDeviceType());
        dto.put("browser", la.getBrowser());
        dto.put("inAppBrowser", la.getInAppBrowser());
        dto.put("firstVisitAt", la.getFirstVisitAt());
        dto.put("convertedAt", la.getConvertedAt());
        dto.put("daysToConvert", la.getDaysToConvert());
        if (includeIp) {
            dto.put("ipAddress", la.getIpAddress());
        }
        return dto;
    }

    public Map<String, Object> toAttributionDto(OrderAttribution oa, boolean includeIp) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("orderId", oa.getOrderId());
        dto.put("orderNumber", oa.getOrderNumber());
        dto.put("channel", oa.getChannel());
        dto.put("firstTouch", oa.getFirstTouch());
        dto.put("lastTouch", oa.getLastTouch());
        dto.put("deviceType", oa.getDeviceType());
        dto.put("browser", oa.getBrowser());
        dto.put("inAppBrowser", oa.getInAppBrowser());
        dto.put("firstVisitAt", oa.getFirstVisitAt());
        dto.put("lastVisitAt", oa.getLastVisitAt());
        dto.put("orderAt", oa.getOrderAt());
        dto.put("daysToConvert", oa.getDaysToConvert());
        dto.put("state", oa.getState());
        dto.put("pincode", oa.getPincode());
        dto.put("isReturningCustomer", oa.getIsReturningCustomer());
        if (includeIp) {
            dto.put("ipAddress", oa.getIpAddress());
        }
        return dto;
    }

    private PeriodMetrics computePeriod(
            LocalDate fromDate,
            LocalDate toDate,
            String channelFilter,
            String orderStatusFilter,
            String paymentStatusFilter,
            String deviceTypeFilter,
            String stateFilter,
            String pincodeFilter) {
        Instant fromInst = fromDate.atStartOfDay(AttributionEnrichmentService.IST_ZONE).toInstant();
        Instant toInst = toDate.plusDays(1).atStartOfDay(AttributionEnrichmentService.IST_ZONE).toInstant();
        LocalDateTime fromLdt = fromDate.atStartOfDay();
        LocalDateTime toLdt = toDate.plusDays(1).atStartOfDay();

        List<Order> orders = findOrdersInRange(fromLdt, toLdt);
        List<MarketingSession> sessions = findSessionsInRange(fromInst, toInst);
        List<LeadAttribution> leads = findLeadsInRange(fromInst, toInst);

        PeriodMetrics m = new PeriodMetrics();
        for (MarketingSession s : sessions) {
            if (matchesSessionFilters(s, channelFilter, deviceTypeFilter)) {
                m.visitors++;
            }
        }
        for (LeadAttribution l : leads) {
            if (!matchesChannel(nonEmpty(l.getChannel(), "Direct"), channelFilter)) continue;
            if ("WHATSAPP_CLICK".equals(l.getLeadType())) m.whatsappClicks++;
            else if ("CALL_CLICK".equals(l.getLeadType())) m.callClicks++;
            else m.enquiries++;
        }

        Map<String, OrderAttribution> attrByOrderId = loadAttributionsForOrders(orders);
        Set<String> seenCheckoutGroups = new HashSet<>();

        for (Order o : orders) {
            OrderAttribution oa = attrByOrderId.get(o.getId());
            if (!matchesOrderFilters(o, oa, channelFilter, orderStatusFilter, paymentStatusFilter, deviceTypeFilter, stateFilter, pincodeFilter)) {
                continue;
            }
            m.totalOrders++;
            double total = orderTotal(o);
            m.createdOrderValue += total;
            boolean paid = isPaid(o);
            String upperStatus = o.getOverallStatus() == null ? "" : o.getOverallStatus().toUpperCase(Locale.ROOT);
            boolean delivered = "DELIVERED".equals(upperStatus);
            boolean cancelled = "CANCELLED".equals(upperStatus);
            boolean rto = RTO_STATUSES.contains(upperStatus);

            if (paid) {
                m.paidOrders++;
                m.paidOrderValue += amountPaid(o);
            }
            if (delivered) {
                m.deliveredOrders++;
                if (paid) m.deliveredRevenue += total;
            } else if (paid && !cancelled && !rto) {
                m.paidNotDeliveredValue += amountPaid(o);
            }
            if (cancelled) {
                m.cancelledOrders++;
                m.cancelledOrderValue += total;
            }
            if (rto) {
                m.rtoOrders++;
                m.rtoOrderValue += total;
            }
            if (o.getFinancialSummary() != null && o.getFinancialSummary().getRefundedTotal() != null) {
                m.refundedValue += o.getFinancialSummary().getRefundedTotal().doubleValue();
            }
            OrderAttribution oa2 = oa;
            String rawGroup = o.getCheckoutGroupId();
            String baseGroup = (rawGroup != null && !rawGroup.isBlank())
                    ? rawGroup.replaceFirst("-S\\d+$", "")
                    : o.getId();
            if (oa2 != null && seenCheckoutGroups.add(baseGroup)) {
                boolean hasPriorOtherCheckout = o.getCustomerId() != null
                        && rawGroup != null
                        && !rawGroup.isBlank()
                        && Boolean.TRUE.equals(oa2.getIsReturningCustomer())
                        && orders.stream().anyMatch(other -> {
                            if (!o.getCustomerId().equals(other.getCustomerId())) return false;
                            String og = other.getCheckoutGroupId();
                            String ob = (og != null && !og.isBlank()) ? og.replaceFirst("-S\\d+$", "") : other.getId();
                            return !ob.equals(baseGroup);
                        });
                boolean isReturning = (rawGroup != null && !rawGroup.isBlank())
                        ? (Boolean.TRUE.equals(oa2.getIsReturningCustomer()) && hasPriorOtherCheckout)
                        : Boolean.TRUE.equals(oa2.getIsReturningCustomer());
                if (isReturning) m.returningCustomers++;
                else m.firstTimeCustomers++;
            }
        }
        return m;
    }

    private Map<String, OrderAttribution> loadAttributionsForOrders(List<Order> orders) {
        List<String> orderIds = new ArrayList<>(orders.size());
        for (Order o : orders) {
            if (o.getId() != null) orderIds.add(o.getId());
        }
        Map<String, OrderAttribution> attrByOrderId = new HashMap<>();
        if (!orderIds.isEmpty()) {
            for (OrderAttribution oa : mongoTemplate.find(
                    Query.query(Criteria.where("orderId").in(orderIds)), OrderAttribution.class)) {
                attrByOrderId.put(oa.getOrderId(), oa);
            }
        }
        return attrByOrderId;
    }

    private boolean matchesSessionFilters(MarketingSession s, String channelFilter, String deviceTypeFilter) {
        if (!matchesChannel(nonEmpty(s.getChannel(), "Direct"), channelFilter)) return false;
        if (deviceTypeFilter != null && !deviceTypeFilter.isBlank() && !"ALL".equalsIgnoreCase(deviceTypeFilter)) {
            String dev = nonEmpty(s.getDeviceType(), "");
            if (!dev.equalsIgnoreCase(deviceTypeFilter.trim())) return false;
        }
        return true;
    }

    private boolean matchesOrderFilters(
            Order o,
            OrderAttribution oa,
            String channelFilter,
            String orderStatusFilter,
            String paymentStatusFilter,
            String deviceTypeFilter,
            String stateFilter,
            String pincodeFilter) {
        AttributionSummary sum = o.getAttributionSummary();
        String ch = oa != null ? nonEmpty(oa.getChannel(), "Unattributed")
                : (sum != null ? nonEmpty(sum.getChannel(), "Unattributed") : "Unattributed");
        if (!matchesChannel(ch, channelFilter)) return false;

        if (orderStatusFilter != null && !orderStatusFilter.isBlank() && !"ALL".equalsIgnoreCase(orderStatusFilter)) {
            String st = nonEmpty(o.getOverallStatus(), "");
            if ("RTO".equalsIgnoreCase(orderStatusFilter.trim())) {
                if (!RTO_STATUSES.contains(st.toUpperCase(Locale.ROOT))) return false;
            } else if (!st.equalsIgnoreCase(orderStatusFilter.trim())) {
                return false;
            }
        }
        if (paymentStatusFilter != null && !paymentStatusFilter.isBlank() && !"ALL".equalsIgnoreCase(paymentStatusFilter)) {
            String pst = o.getPayment() != null ? nonEmpty(o.getPayment().getStatus(), "") : "";
            if (!pst.equalsIgnoreCase(paymentStatusFilter.trim())) return false;
        }
        if (deviceTypeFilter != null && !deviceTypeFilter.isBlank() && !"ALL".equalsIgnoreCase(deviceTypeFilter)) {
            String dev = oa != null ? nonEmpty(oa.getDeviceType(), "") : "";
            if (!dev.equalsIgnoreCase(deviceTypeFilter.trim())) return false;
        }
        if (stateFilter != null && !stateFilter.isBlank()) {
            String st = oa != null && oa.getState() != null && !oa.getState().isBlank()
                    ? oa.getState()
                    : (o.getShippingAddress() != null ? nonEmpty(o.getShippingAddress().getState(), "") : "");
            if (!st.toLowerCase(Locale.ROOT).contains(stateFilter.trim().toLowerCase(Locale.ROOT))) return false;
        }
        if (pincodeFilter != null && !pincodeFilter.isBlank()) {
            String pin = oa != null && oa.getPincode() != null && !oa.getPincode().isBlank()
                    ? oa.getPincode()
                    : (o.getShippingAddress() != null ? nonEmpty(o.getShippingAddress().getPincode(), "") : "");
            if (!pin.toLowerCase(Locale.ROOT).contains(pincodeFilter.trim().toLowerCase(Locale.ROOT))) return false;
        }
        return true;
    }

    public List<Order> findOrdersInRange(LocalDateTime fromLdt, LocalDateTime toLdt) {
        return mongoTemplate.find(
                Query.query(Criteria.where("placedAt").gte(fromLdt).lt(toLdt)), Order.class);
    }

    private List<MarketingSession> findSessionsInRange(Instant fromInst, Instant toInst) {
        return mongoTemplate.find(
                Query.query(Criteria.where("visitedAt").gte(fromInst).lt(toInst)), MarketingSession.class);
    }

    private List<LeadAttribution> findLeadsInRange(Instant fromInst, Instant toInst) {
        List<LeadAttribution> all = mongoTemplate.find(
                Query.query(Criteria.where("convertedAt").gte(fromInst).lt(toInst)), LeadAttribution.class);
        if (all.isEmpty()) return all;

        Set<String> partnerIds = new HashSet<>();
        Set<String> bulkIds = new HashSet<>();
        for (LeadAttribution l : all) {
            if ("PARTNER_LEAD".equals(l.getLeadType()) && l.getLeadId() != null) {
                partnerIds.add(l.getLeadId());
            } else if ("BULK_ENQUIRY".equals(l.getLeadType()) && l.getLeadId() != null) {
                bulkIds.add(l.getLeadId());
            }
        }

        Set<String> existingPartnerIds = new HashSet<>();
        if (!partnerIds.isEmpty()) {
            Query pq = Query.query(Criteria.where("_id").in(partnerIds));
            pq.fields().include("_id");
            for (var doc : mongoTemplate.find(pq, com.ebs.biocrop.entity.PartnerLead.class)) {
                existingPartnerIds.add(doc.getId());
            }
        }
        Set<String> existingBulkIds = new HashSet<>();
        if (!bulkIds.isEmpty()) {
            Query bq = Query.query(Criteria.where("_id").in(bulkIds));
            bq.fields().include("_id");
            for (var doc : mongoTemplate.find(bq, com.ebs.biocrop.entity.BulkEnquiry.class)) {
                existingBulkIds.add(doc.getId());
            }
        }

        List<LeadAttribution> filtered = new ArrayList<>(all.size());
        for (LeadAttribution l : all) {
            if ("PARTNER_LEAD".equals(l.getLeadType()) && l.getLeadId() != null
                    && !existingPartnerIds.contains(l.getLeadId())) {
                continue;
            }
            if ("BULK_ENQUIRY".equals(l.getLeadType()) && l.getLeadId() != null
                    && !existingBulkIds.contains(l.getLeadId())) {
                continue;
            }
            filtered.add(l);
        }
        return filtered;
    }

    private static boolean isPaid(Order o) {
        return o.getPayment() != null && "CAPTURED".equalsIgnoreCase(o.getPayment().getStatus());
    }

    private static double orderTotal(Order o) {
        if (o.getFinancialSummary() == null) return 0.0;
        if (o.getFinancialSummary().getOriginalOrderTotal() != null) {
            return o.getFinancialSummary().getOriginalOrderTotal().doubleValue();
        }
        return o.getFinancialSummary().getCurrentOrderTotal() != null
                ? o.getFinancialSummary().getCurrentOrderTotal().doubleValue()
                : 0.0;
    }

    private static double amountPaid(Order o) {
        if (o.getPayment() == null || o.getPayment().getAmountPaid() == null) return 0.0;
        return o.getPayment().getAmountPaid().doubleValue();
    }

    private static String campaignKey(String camp, String src, String med, String id) {
        return (nonEmpty(camp, "") + "|" + nonEmpty(src, "") + "|" + nonEmpty(med, "") + "|" + nonEmpty(id, ""))
                .toLowerCase(Locale.ROOT);
    }

    private static boolean matchesChannel(String ch, String filter) {
        if (filter == null || filter.isBlank() || "ALL".equalsIgnoreCase(filter)) return true;
        return nonEmpty(ch, "Direct").equalsIgnoreCase(filter.trim());
    }

    private static String cleanUrl(String url) {
        if (url == null || url.isBlank()) return "";
        int q = url.indexOf('?');
        return q > 0 ? url.substring(0, q) : url;
    }

    private static String nonEmpty(String v, String fallback) {
        return (v == null || v.isBlank()) ? fallback : v.trim();
    }

    private static class PeriodMetrics {
        long visitors, enquiries, whatsappClicks, callClicks;
        long totalOrders, paidOrders, deliveredOrders, cancelledOrders, rtoOrders;
        long firstTimeCustomers, returningCustomers;
        double createdOrderValue, paidOrderValue, deliveredRevenue, paidNotDeliveredValue;
        double cancelledOrderValue, rtoOrderValue, refundedValue;

        Map<String, Object> toMap() {
            double convRate = visitors > 0 ? (totalOrders * 100.0) / visitors : 0.0;
            double leadToOrder = enquiries > 0 ? (totalOrders * 100.0) / enquiries : 0.0;
            double aov = deliveredOrders > 0
                    ? deliveredRevenue / deliveredOrders
                    : (paidOrders > 0
                            ? paidOrderValue / paidOrders
                            : (totalOrders > 0 ? createdOrderValue / totalOrders : 0.0));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("visitors", visitors);
            m.put("enquiries", enquiries);
            m.put("whatsappClicks", whatsappClicks);
            m.put("callClicks", callClicks);
            m.put("totalOrders", totalOrders);
            m.put("paidOrders", paidOrders);
            m.put("deliveredOrders", deliveredOrders);
            m.put("cancelledOrders", cancelledOrders);
            m.put("rtoOrders", rtoOrders);
            m.put("createdOrderValue", Math.round(createdOrderValue * 100.0) / 100.0);
            m.put("paidOrderValue", Math.round(paidOrderValue * 100.0) / 100.0);
            m.put("deliveredRevenue", Math.round(deliveredRevenue * 100.0) / 100.0);
            m.put("paidNotDeliveredValue", Math.round(paidNotDeliveredValue * 100.0) / 100.0);
            m.put("cancelledOrderValue", Math.round(cancelledOrderValue * 100.0) / 100.0);
            m.put("rtoOrderValue", Math.round(rtoOrderValue * 100.0) / 100.0);
            m.put("refundedValue", Math.round(refundedValue * 100.0) / 100.0);
            m.put("conversionRate", Math.round(convRate * 100.0) / 100.0);
            m.put("leadToOrderRate", Math.round(leadToOrder * 100.0) / 100.0);
            m.put("aov", Math.round(aov * 100.0) / 100.0);
            m.put("firstTimeCustomers", firstTimeCustomers);
            m.put("returningCustomers", returningCustomers);
            return m;
        }
    }

    private static class ChannelAcc {
        final String channel;
        long visitors, leads, orders, paidOrders, deliveredOrders, cancelledOrders, rtoOrders;
        double createdOrderValue, paidOrderValue, deliveredRevenue, cancelledValue, rtoValue;
        long totalDaysToConvert, daysSamples;
        final Set<String> customerIds = new HashSet<>();

        ChannelAcc(String channel) { this.channel = channel; }

        Map<String, Object> toMap() {
            double aov = deliveredOrders > 0
                    ? deliveredRevenue / deliveredOrders
                    : (paidOrders > 0
                            ? paidOrderValue / paidOrders
                            : (orders > 0 ? createdOrderValue / orders : 0.0));
            double convRate = visitors > 0 ? (orders * 100.0) / visitors : 0.0;
            double avgDays = daysSamples > 0 ? (totalDaysToConvert * 1.0) / daysSamples : 0.0;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("channel", channel);
            m.put("visitors", visitors);
            m.put("uniqueCustomers", customerIds.size());
            m.put("leads", leads);
            m.put("orders", orders);
            m.put("paidOrders", paidOrders);
            m.put("deliveredOrders", deliveredOrders);
            m.put("cancelledOrders", cancelledOrders);
            m.put("rtoOrders", rtoOrders);
            m.put("createdOrderValue", Math.round(createdOrderValue * 100.0) / 100.0);
            m.put("paidOrderValue", Math.round(paidOrderValue * 100.0) / 100.0);
            m.put("deliveredRevenue", Math.round(deliveredRevenue * 100.0) / 100.0);
            m.put("aov", Math.round(aov * 100.0) / 100.0);
            m.put("conversionRate", Math.round(convRate * 100.0) / 100.0);
            m.put("avgDaysToConvert", Math.round(avgDays * 10.0) / 10.0);
            return m;
        }
    }

    private static class CampaignAcc {
        final String utmCampaign, utmSource, utmMedium, utmId, channel;
        long visitors, leads, orders, paidOrders, deliveredOrders, cancelledOrders, rtoOrders;
        double createdOrderValue, deliveredRevenue;

        CampaignAcc(String c, String s, String m, String id, String ch) {
            this.utmCampaign = nonEmpty(c, "");
            this.utmSource = nonEmpty(s, "");
            this.utmMedium = nonEmpty(m, "");
            this.utmId = nonEmpty(id, "");
            this.channel = ch;
        }

        Map<String, Object> toMap() {
            double aov = deliveredOrders > 0
                    ? deliveredRevenue / deliveredOrders
                    : (orders > 0 ? createdOrderValue / orders : 0.0);
            double convRate = visitors > 0 ? (orders * 100.0) / visitors : 0.0;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("utmCampaign", utmCampaign);
            m.put("utmSource", utmSource);
            m.put("utmMedium", utmMedium);
            m.put("utmId", utmId);
            m.put("channel", channel);
            m.put("visitors", visitors);
            m.put("leads", leads);
            m.put("orders", orders);
            m.put("paidOrders", paidOrders);
            m.put("deliveredOrders", deliveredOrders);
            m.put("cancelledOrders", cancelledOrders);
            m.put("rtoOrders", rtoOrders);
            m.put("createdOrderValue", Math.round(createdOrderValue * 100.0) / 100.0);
            m.put("deliveredRevenue", Math.round(deliveredRevenue * 100.0) / 100.0);
            m.put("aov", Math.round(aov * 100.0) / 100.0);
            m.put("conversionRate", Math.round(convRate * 100.0) / 100.0);
            return m;
        }
    }

    private static class LandingAcc {
        final String landingPageUrl, channel, utmCampaign;
        long visitors, leads, orders, deliveredOrders;
        double deliveredRevenue;

        LandingAcc(String url, String ch, String camp) {
            this.landingPageUrl = url;
            this.channel = ch;
            this.utmCampaign = camp;
        }

        Map<String, Object> toMap() {
            double convRate = visitors > 0 ? (orders * 100.0) / visitors : 0.0;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("landingPageUrl", landingPageUrl);
            m.put("channel", channel);
            m.put("utmCampaign", utmCampaign);
            m.put("visitors", visitors);
            m.put("leads", leads);
            m.put("orders", orders);
            m.put("deliveredOrders", deliveredOrders);
            m.put("deliveredRevenue", Math.round(deliveredRevenue * 100.0) / 100.0);
            m.put("conversionRate", Math.round(convRate * 100.0) / 100.0);
            return m;
        }
    }
}

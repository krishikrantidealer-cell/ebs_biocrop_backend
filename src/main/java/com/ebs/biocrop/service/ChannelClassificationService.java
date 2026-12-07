package com.ebs.biocrop.service;

import com.ebs.biocrop.entity.TouchPoint;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Centralized 13-rule marketing channel classification engine.
 * Rules are evaluated strictly top-to-bottom; first match wins.
 */
@Service
public class ChannelClassificationService {

    private static final Set<String> META_SOURCES = Set.of("facebook", "fb", "instagram", "ig", "meta");
    private static final Set<String> PAID_SOCIAL_MEDIUMS = Set.of("paid_social", "paid", "cpc", "sales");
    private static final Set<String> EMAIL_SMS_MEDIUMS = Set.of("email", "sms");
    private static final List<String> AI_REFERRER_DOMAINS = List.of(
            "chatgpt.com", "chat.openai.com", "perplexity.ai",
            "gemini.google.com", "copilot.microsoft.com", "claude.ai"
    );
    private static final List<String> ORGANIC_SEARCH_DOMAINS = List.of(
            "google.", "bing.com", "yahoo.", "duckduckgo.com", "yandex."
    );
    private static final List<String> ORGANIC_SOCIAL_DOMAINS = List.of(
            "facebook.com", "instagram.com", "youtube.com", "linkedin.com", "t.co"
    );

    public String classify(TouchPoint tp) {
        if (tp == null) {
            return "Direct";
        }
        String source = lower(tp.getUtmSource());
        String medium = lower(tp.getUtmMedium());
        String campaign = lower(tp.getUtmCampaign());
        String referrer = lower(tp.getReferrer());

        // 1. Google Ads
        if (notBlank(tp.getGclid()) || notBlank(tp.getGbraid()) || notBlank(tp.getWbraid())
                || ("google".equals(source) && "cpc".equals(medium))) {
            return "Google Ads";
        }
        // 2. Meta Ads
        if (META_SOURCES.contains(source) && PAID_SOCIAL_MEDIUMS.contains(medium)) {
            return "Meta Ads";
        }
        // 3. Microsoft Ads
        if (notBlank(tp.getMsclkid()) || ("bing".equals(source) && "cpc".equals(medium))) {
            return "Microsoft Ads";
        }
        // 4. Google Business Profile
        if ("google".equals(source) && "gbp".equals(campaign)) {
            return "Google Business Profile";
        }
        // 5. GMC Free Listing
        if ("free_listing".equals(medium) || (notBlank(tp.getSrsltid()) && !notBlank(tp.getGclid()))) {
            return "GMC Free Listing";
        }
        // 6. WhatsApp
        if ("whatsapp".equals(source) || referrer.contains("whatsapp") || referrer.contains("wa.me")) {
            return "WhatsApp";
        }
        // 7. Email / SMS
        if (EMAIL_SMS_MEDIUMS.contains(medium)) {
            return "Email / SMS";
        }
        // 8. Other campaign
        if (notBlank(source)) {
            return "Other Campaign";
        }
        // 9. AI Search
        if (containsAny(referrer, AI_REFERRER_DOMAINS)) {
            return "AI Search";
        }
        // 10. Organic Search
        if (containsAny(referrer, ORGANIC_SEARCH_DOMAINS)) {
            return "Organic Search";
        }
        // 11. Organic Social
        if (containsAny(referrer, ORGANIC_SOCIAL_DOMAINS) || notBlank(tp.getFbclid())) {
            return "Organic Social";
        }
        // 12. Referral
        if (notBlank(referrer)) {
            return "Referral";
        }
        // 13. Direct
        return "Direct";
    }

    private static String lower(String val) {
        return val == null ? "" : val.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean notBlank(String val) {
        return val != null && !val.trim().isEmpty();
    }

    private static boolean containsAny(String haystack, List<String> needles) {
        if (haystack.isEmpty()) return false;
        for (String n : needles) {
            if (haystack.contains(n)) return true;
        }
        return false;
    }
}

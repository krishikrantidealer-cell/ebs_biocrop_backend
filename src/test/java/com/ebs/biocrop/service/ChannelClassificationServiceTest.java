package com.ebs.biocrop.service;

import com.ebs.biocrop.entity.TouchPoint;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChannelClassificationServiceTest {

    private final ChannelClassificationService service = new ChannelClassificationService();

    @Test
    void testNullAndDirectFallback() {
        assertEquals("Direct", service.classify(null));
        assertEquals("Direct", service.classify(new TouchPoint()));
    }

    @Test
    void testGoogleAdsRules() {
        TouchPoint gclid = new TouchPoint();
        gclid.setGclid("Cj0KCQjw123");
        assertEquals("Google Ads", service.classify(gclid));

        TouchPoint gbraid = new TouchPoint();
        gbraid.setGbraid("0AAAAADabc");
        assertEquals("Google Ads", service.classify(gbraid));

        TouchPoint wbraid = new TouchPoint();
        wbraid.setWbraid("CloKCQjwxyz");
        assertEquals("Google Ads", service.classify(wbraid));

        TouchPoint utmGoogle = new TouchPoint();
        utmGoogle.setUtmSource("Google");
        utmGoogle.setUtmMedium("CPC");
        assertEquals("Google Ads", service.classify(utmGoogle));
    }

    @Test
    void testMetaAdsRules() {
        TouchPoint fbPaid = new TouchPoint();
        fbPaid.setUtmSource("Facebook");
        fbPaid.setUtmMedium("paid_social");
        fbPaid.setFbclid("IwAR123");
        assertEquals("Meta Ads", service.classify(fbPaid));

        TouchPoint igCpc = new TouchPoint();
        igCpc.setUtmSource("ig");
        igCpc.setUtmMedium("cpc");
        assertEquals("Meta Ads", service.classify(igCpc));
    }

    @Test
    void testMicrosoftAdsRules() {
        TouchPoint msclkid = new TouchPoint();
        msclkid.setMsclkid("ms123");
        assertEquals("Microsoft Ads", service.classify(msclkid));

        TouchPoint bingCpc = new TouchPoint();
        bingCpc.setUtmSource("bing");
        bingCpc.setUtmMedium("cpc");
        assertEquals("Microsoft Ads", service.classify(bingCpc));
    }

    @Test
    void testGoogleBusinessProfile() {
        TouchPoint gbp = new TouchPoint();
        gbp.setUtmSource("google");
        gbp.setUtmCampaign("GBP");
        assertEquals("Google Business Profile", service.classify(gbp));
    }

    @Test
    void testGmcFreeListingVsGoogleAdsPriority() {
        TouchPoint freeListing = new TouchPoint();
        freeListing.setSrsltid("AfmBOoo123");
        assertEquals("GMC Free Listing", service.classify(freeListing));

        TouchPoint paidShopping = new TouchPoint();
        paidShopping.setSrsltid("AfmBOoo123");
        paidShopping.setGclid("Cj0KCQjw123");
        assertEquals("Google Ads", service.classify(paidShopping));
    }

    @Test
    void testWhatsAppEmailSmsAndOtherCampaign() {
        TouchPoint wa = new TouchPoint();
        wa.setUtmSource("whatsapp");
        assertEquals("WhatsApp", service.classify(wa));

        TouchPoint waRef = new TouchPoint();
        waRef.setReferrer("https://l.wa.me/");
        assertEquals("WhatsApp", service.classify(waRef));

        TouchPoint email = new TouchPoint();
        email.setUtmMedium("email");
        assertEquals("Email / SMS", service.classify(email));

        TouchPoint other = new TouchPoint();
        other.setUtmSource("agri_expo");
        assertEquals("Other Campaign", service.classify(other));
    }

    @Test
    void testAiSearchOrganicSearchOrganicSocialAndReferral() {
        TouchPoint ai = new TouchPoint();
        ai.setReferrer("https://chatgpt.com/");
        assertEquals("AI Search", service.classify(ai));

        TouchPoint organic = new TouchPoint();
        organic.setReferrer("https://www.google.co.in/");
        assertEquals("Organic Search", service.classify(organic));

        TouchPoint social = new TouchPoint();
        social.setReferrer("https://www.instagram.com/");
        assertEquals("Organic Social", service.classify(social));

        TouchPoint fbclidOnly = new TouchPoint();
        fbclidOnly.setFbclid("IwAR999");
        assertEquals("Organic Social", service.classify(fbclidOnly));

        TouchPoint referral = new TouchPoint();
        referral.setReferrer("https://krishijagran.com/news");
        assertEquals("Referral", service.classify(referral));
    }
}

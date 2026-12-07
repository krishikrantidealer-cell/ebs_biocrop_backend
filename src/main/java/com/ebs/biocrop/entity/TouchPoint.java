package com.ebs.biocrop.entity;

import java.time.Instant;

public class TouchPoint {
    private String channel;
    private String utmSource;
    private String utmMedium;
    private String utmCampaign;
    private String utmTerm;
    private String utmContent;
    private String utmId;
    private String fbclid;
    private String gclid;
    private String gbraid;
    private String wbraid;
    private String srsltid;
    private String msclkid;
    private String referrer;
    private String landingPageUrl;
    private Instant visitedAt;

    public String getChannel() { return channel; }
    public void setChannel(String channel) { this.channel = channel; }

    public String getUtmSource() { return utmSource; }
    public void setUtmSource(String utmSource) { this.utmSource = utmSource; }

    public String getUtmMedium() { return utmMedium; }
    public void setUtmMedium(String utmMedium) { this.utmMedium = utmMedium; }

    public String getUtmCampaign() { return utmCampaign; }
    public void setUtmCampaign(String utmCampaign) { this.utmCampaign = utmCampaign; }

    public String getUtmTerm() { return utmTerm; }
    public void setUtmTerm(String utmTerm) { this.utmTerm = utmTerm; }

    public String getUtmContent() { return utmContent; }
    public void setUtmContent(String utmContent) { this.utmContent = utmContent; }

    public String getUtmId() { return utmId; }
    public void setUtmId(String utmId) { this.utmId = utmId; }

    public String getFbclid() { return fbclid; }
    public void setFbclid(String fbclid) { this.fbclid = fbclid; }

    public String getGclid() { return gclid; }
    public void setGclid(String gclid) { this.gclid = gclid; }

    public String getGbraid() { return gbraid; }
    public void setGbraid(String gbraid) { this.gbraid = gbraid; }

    public String getWbraid() { return wbraid; }
    public void setWbraid(String wbraid) { this.wbraid = wbraid; }

    public String getSrsltid() { return srsltid; }
    public void setSrsltid(String srsltid) { this.srsltid = srsltid; }

    public String getMsclkid() { return msclkid; }
    public void setMsclkid(String msclkid) { this.msclkid = msclkid; }

    public String getReferrer() { return referrer; }
    public void setReferrer(String referrer) { this.referrer = referrer; }

    public String getLandingPageUrl() { return landingPageUrl; }
    public void setLandingPageUrl(String landingPageUrl) { this.landingPageUrl = landingPageUrl; }

    public Instant getVisitedAt() { return visitedAt; }
    public void setVisitedAt(Instant visitedAt) { this.visitedAt = visitedAt; }
}

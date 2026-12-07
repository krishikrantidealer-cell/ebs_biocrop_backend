package com.ebs.biocrop.entity;

public class AttributionSummary {
    private String channel;
    private String firstTouchChannel;
    private String utmSource;
    private String utmMedium;
    private String utmCampaign;
    private String utmId;
    private Integer daysToConvert;

    public AttributionSummary() {}

    public AttributionSummary(String channel, String firstTouchChannel, String utmSource,
                              String utmMedium, String utmCampaign, String utmId, Integer daysToConvert) {
        this.channel = channel;
        this.firstTouchChannel = firstTouchChannel;
        this.utmSource = utmSource;
        this.utmMedium = utmMedium;
        this.utmCampaign = utmCampaign;
        this.utmId = utmId;
        this.daysToConvert = daysToConvert;
    }

    public String getChannel() { return channel; }
    public void setChannel(String channel) { this.channel = channel; }

    public String getFirstTouchChannel() { return firstTouchChannel; }
    public void setFirstTouchChannel(String firstTouchChannel) { this.firstTouchChannel = firstTouchChannel; }

    public String getUtmSource() { return utmSource; }
    public void setUtmSource(String utmSource) { this.utmSource = utmSource; }

    public String getUtmMedium() { return utmMedium; }
    public void setUtmMedium(String utmMedium) { this.utmMedium = utmMedium; }

    public String getUtmCampaign() { return utmCampaign; }
    public void setUtmCampaign(String utmCampaign) { this.utmCampaign = utmCampaign; }

    public String getUtmId() { return utmId; }
    public void setUtmId(String utmId) { this.utmId = utmId; }

    public Integer getDaysToConvert() { return daysToConvert; }
    public void setDaysToConvert(Integer daysToConvert) { this.daysToConvert = daysToConvert; }
}

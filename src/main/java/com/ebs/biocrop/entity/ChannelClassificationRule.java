package com.ebs.biocrop.entity;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import java.time.Instant;
import java.util.List;

@Document(collection = "channel_classification_rules")
public class ChannelClassificationRule {
    @Id
    private String id;
    private int priority;
    private String channelName;
    private boolean enabled = true;
    private List<RuleCondition> conditions;
    private String description;
    private String updatedBy;
    private Instant updatedAt = Instant.now();

    public static class RuleCondition {
        private String field; // utm_source, utm_medium, utm_campaign, gclid, gbraid, wbraid, fbclid, srsltid, msclkid, referrer
        private String operator; // EQUALS, IN, CONTAINS, PRESENT, ABSENT
        private List<String> values;

        public RuleCondition() {}

        public RuleCondition(String field, String operator, List<String> values) {
            this.field = field;
            this.operator = operator;
            this.values = values;
        }

        public String getField() { return field; }
        public void setField(String field) { this.field = field; }

        public String getOperator() { return operator; }
        public void setOperator(String operator) { this.operator = operator; }

        public List<String> getValues() { return values; }
        public void setValues(List<String> values) { this.values = values; }
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public int getPriority() { return priority; }
    public void setPriority(int priority) { this.priority = priority; }

    public String getChannelName() { return channelName; }
    public void setChannelName(String channelName) { this.channelName = channelName; }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public List<RuleCondition> getConditions() { return conditions; }
    public void setConditions(List<RuleCondition> conditions) { this.conditions = conditions; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}

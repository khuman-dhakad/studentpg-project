package com.studentpg.modules.admin.dto.request;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotNull;

public class FeaturedPGRequest {

    @NotNull(message = "featured boolean field is required.")
    private Boolean featured;

    private JsonNode expectedVersion;

    public FeaturedPGRequest() {
    }

    public Boolean getFeatured() {
        return featured;
    }

    public void setFeatured(Boolean featured) {
        this.featured = featured;
    }

    public JsonNode getExpectedVersion() {
        return expectedVersion;
    }

    public void setExpectedVersion(JsonNode expectedVersion) {
        this.expectedVersion = expectedVersion;
    }
}

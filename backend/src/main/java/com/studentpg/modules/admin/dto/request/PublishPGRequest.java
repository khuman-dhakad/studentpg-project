package com.studentpg.modules.admin.dto.request;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotNull;

public class PublishPGRequest {

    @NotNull(message = "published boolean field is required.")
    private Boolean published;

    private JsonNode expectedVersion;

    public PublishPGRequest() {
    }

    public Boolean getPublished() {
        return published;
    }

    public void setPublished(Boolean published) {
        this.published = published;
    }

    public JsonNode getExpectedVersion() {
        return expectedVersion;
    }

    public void setExpectedVersion(JsonNode expectedVersion) {
        this.expectedVersion = expectedVersion;
    }
}

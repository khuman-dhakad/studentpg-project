package com.studentpg.modules.admin.dto.request;

import com.fasterxml.jackson.databind.JsonNode;

public class ApprovePGRequest {

    private JsonNode expectedVersion;

    public ApprovePGRequest() {
    }

    public JsonNode getExpectedVersion() {
        return expectedVersion;
    }

    public void setExpectedVersion(JsonNode expectedVersion) {
        this.expectedVersion = expectedVersion;
    }
}

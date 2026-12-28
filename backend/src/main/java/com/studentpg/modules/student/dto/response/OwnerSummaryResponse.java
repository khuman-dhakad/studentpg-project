package com.studentpg.modules.student.dto.response;

public class OwnerSummaryResponse {

    private String id;
    private String name;
    private String phone;
    private String whatsappNumber;
    private boolean verified;

    public OwnerSummaryResponse() {
    }

    public OwnerSummaryResponse(String id, String name, String phone,
                                String whatsappNumber, boolean verified) {
        this.id = id;
        this.name = name;
        this.phone = phone;
        this.whatsappNumber = whatsappNumber;
        this.verified = verified;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getWhatsappNumber() {
        return whatsappNumber;
    }

    public void setWhatsappNumber(String whatsappNumber) {
        this.whatsappNumber = whatsappNumber;
    }

    public boolean isVerified() {
        return verified;
    }

    public void setVerified(boolean verified) {
        this.verified = verified;
    }
}

package com.studentpg.modules.pg.entity;

import java.util.Objects;

public class PGImage {

    private String publicId;
    private String url;

    public PGImage() {}

    public PGImage(String publicId, String url) {
        this.publicId = publicId;
        this.url = url;
    }

    public String getPublicId() { return publicId; }
    public void setPublicId(String publicId) { this.publicId = publicId; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PGImage that)) return false;
        return Objects.equals(publicId, that.publicId)
                && Objects.equals(url, that.url);
    }

    @Override
    public int hashCode() {
        return Objects.hash(publicId, url);
    }
}
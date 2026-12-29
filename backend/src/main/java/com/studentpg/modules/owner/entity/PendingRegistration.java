package com.studentpg.modules.owner.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/**
 * Isolated pre-verification registration challenge stored outside the {@code owners} collection.
 * Multiple pending challenges may exist concurrently for the same email (rate-limited per email)
 * so one registration attempt can never overwrite or activate another attempt's credentials.
 *
 * Production deployment prerequisites (MONGO_AUTO_INDEX=false):
 * - Optional TTL cleanup index (must NEVER replace explicit expiry validation):
 *   db.pending_registrations.createIndex({ expiresAt: 1 }, { expireAfterSeconds: 0, name: "pending_reg_ttl_idx" })
 * - Supporting lookup index:
 *   db.pending_registrations.createIndex({ email: 1 }, { name: "pending_reg_email_idx" })
 */
@Document(collection = "pending_registrations")
public class PendingRegistration {

    @Id
    private String id; // Cryptographically random 128-bit hex challengeId (32 hex chars)

    @Indexed
    private String email;

    private String name;
    private String phone;
    private String whatsappNumber;

    @JsonIgnore
    private String passwordHash;

    @JsonIgnore
    private String otpHash;

    @JsonIgnore
    private long otpExpiry;

    @JsonIgnore
    private int otpAttempts = 0;

    private Instant createdAt;
    private Instant expiresAt;

    public PendingRegistration() {
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }

    public String getWhatsappNumber() { return whatsappNumber; }
    public void setWhatsappNumber(String whatsappNumber) { this.whatsappNumber = whatsappNumber; }

    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }

    public String getOtpHash() { return otpHash; }
    public void setOtpHash(String otpHash) { this.otpHash = otpHash; }

    public long getOtpExpiry() { return otpExpiry; }
    public void setOtpExpiry(long otpExpiry) { this.otpExpiry = otpExpiry; }

    public int getOtpAttempts() { return otpAttempts; }
    public void setOtpAttempts(int otpAttempts) { this.otpAttempts = otpAttempts; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
}

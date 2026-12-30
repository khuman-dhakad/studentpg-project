package com.studentpg.modules.pg.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.studentpg.modules.owner.entity.Owner;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Transient;
import org.springframework.data.annotation.Version;
import org.springframework.data.domain.Persistable;
import org.springframework.data.mongodb.core.geo.GeoJsonPoint;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.index.GeoSpatialIndexType;
import org.springframework.data.mongodb.core.index.GeoSpatialIndexed;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.index.TextIndexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.util.ArrayList;
import java.util.List;
import java.math.BigDecimal;
import java.time.Instant;
import com.studentpg.modules.pg.entity.Gender;
import com.studentpg.modules.pg.entity.RoomType;
import com.studentpg.modules.pg.entity.Category;
import com.studentpg.modules.pg.entity.ApprovalStatus;
@Document(collection = "pgs")
@CompoundIndexes({
        @CompoundIndex(
                name = "status_city_idx",
                def = "{'approvalStatus': 1, 'city': 1}"
        ),
        @CompoundIndex(
                name = "status_gender_idx",
                def = "{'approvalStatus': 1, 'gender': 1}"
        ),
        @CompoundIndex(
                name = "status_rent_idx",
                def = "{'approvalStatus': 1, 'rent': 1}"
        ),
        @CompoundIndex(
                name = "status_submitted_idx",
                def = "{'approvalStatus': 1, 'submittedAt': -1}"
        )
})
public class PG implements Persistable<String> {




    

    @Id
    private String id;

    @Version
    private Long version;

    @Indexed
    private String ownerId;

    private transient Owner owner;


    @Size(max=100)
    @NotBlank(message = "PG name is required")
    @TextIndexed(weight = 3)
    private String pgName;

    @Size(max=300)
    @NotBlank
    @TextIndexed(weight = 2)
    private String address;

    @Size(max=1000)
    @TextIndexed(weight = 1)
    private String description;

    @Size(max=80)
    @NotBlank
    @TextIndexed(weight = 2)
    private String city;

    @Size(max=80)
    @NotBlank
    private String state;

    @GeoSpatialIndexed(
            type = GeoSpatialIndexType.GEO_2DSPHERE,
            name = "pg_location_2dsphere_idx"
    )
    private GeoJsonPoint location;

    @Transient
    private Double latitude;

    @Transient
    private Double longitude;

    // Runtime-only deserialization tracking (never persisted to MongoDB).
    @Transient
    @JsonIgnore
    private boolean locationProvided;

    @Transient
    @JsonIgnore
    private boolean latitudeProvided;

    @Transient
    @JsonIgnore
    private boolean longitudeProvided;

    @Transient
    @JsonIgnore
    private GeoJsonPoint suppliedLocation;

    @Transient
    @JsonIgnore
    private Double suppliedLatitude;

    @Transient
    @JsonIgnore
    private Double suppliedLongitude;

    @NotBlank
    @Pattern(regexp="^[0-9]{6}$")
    private String pincode;
    @NotBlank
    private String landmark;
    @NotNull
    private Category category;

    @Positive
    @Indexed
    private BigDecimal rent;

    
    @PositiveOrZero
    private BigDecimal securityDeposit;
    @NotBlank
    private String noticePeriod;
    @NotNull
    private Gender gender;
    @NotNull
    private RoomType roomType;

    private PropertyType propertyType = PropertyType.PG;

    @Valid
    @Size(max = 4)
    private List<RoomPriceEntry> roomPricing = new ArrayList<>();

    /*
     * Future monetization flags (schema-only in V1; no active payment UI)
     */
    @Field("isFeatured")
    @JsonProperty("isFeatured")
    private boolean isFeatured = false;

    private Instant featuredUntil;

    private boolean published = true;

    /*
     * Transient read-only enrichment fields populated exclusively for Admin APIs
     */
    @Transient
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String ownerName;

    @Transient
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String ownerPhone;

    @Transient
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String ownerMaskedAadhaar;

    @Transient
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String ownerVerificationStatus;

    /*
     * Write-only onboarding/verification inputs (never persisted on PG documents)
     */
    @Transient
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String contactPhone;

    @Transient
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String confirmContactPhone;

    @Transient
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String aadhaarNumber;


    /*
     * ============================================================
     * AMENITIES
     * ============================================================
     */

    private boolean foodAvailable;

    private boolean wifiAvailable;

    private boolean parkingAvailable;

    private boolean laundryAvailable;

    private boolean acAvailable;

    private boolean powerBackup;


    /*
     * ============================================================
     * APPROVAL
     * ============================================================
     */

    @NotNull
    @Indexed
private ApprovalStatus approvalStatus = ApprovalStatus.PENDING;


private String rejectionReason;

private Instant rejectedAt;

private String rejectedBy;
 
private String approvedBy;

private Instant approvedAt;

private Instant submittedAt = Instant.now();
    /*
     * ============================================================
     * IMAGES
     * ============================================================
     */

    @Size(max=15)
    private List<PGImage> images = new ArrayList<>( );


    /*
     * ============================================================
     * CONSTRUCTOR
     * ============================================================
     */

    public PG() {
    }

 /*
 * ============================================================
 * APPROVAL
 * ============================================================
 */


    /*
     * ============================================================
     * GETTERS AND SETTERS
     * ============================================================
     */

    public Instant getSubmittedAt() {
    return submittedAt;
}
public void setSubmittedAt(Instant submittedAt) {
    this.submittedAt = submittedAt;
}

    public String getRejectionReason() {
    return rejectionReason;
}

public void setRejectionReason(String rejectionReason) {
    this.rejectionReason = rejectionReason;
}

public Instant getRejectedAt() {
    return rejectedAt;
}

public void setRejectedAt(Instant rejectedAt) {
    this.rejectedAt = rejectedAt;
}

public String getRejectedBy() {
    return rejectedBy;
}

public void setRejectedBy(String rejectedBy) {
    this.rejectedBy = rejectedBy;
}



public String getApprovedBy() {
    return approvedBy;
}

public void setApprovedBy(String approvedBy) {
    this.approvedBy = approvedBy;
}

public java.time.Instant getApprovedAt() {
    return approvedAt;
}

public void setApprovedAt(java.time.Instant approvedAt) {
    this.approvedAt = approvedAt;
}




    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    @Override
    @JsonIgnore
    public boolean isNew() {
        return id == null || id.isBlank();
    }


    public String getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(String ownerId) {
        this.ownerId = ownerId;
    }


    public Owner getOwner() {
        return owner;
    }

    public void setOwner(Owner owner) {
        this.owner = owner;
    }


    public String getPgName() {
        return pgName;
    }

    public void setPgName(String pgName) {
        this.pgName = pgName;
    }


    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }


    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }


    public String getCity() {
        return city;
    }

    public void setCity(String city) {
        this.city = city;
    }


    public String getState() {
        return state;
    }

    public void setState(String state) {
        this.state = state;
    }

    public GeoJsonPoint getLocation() {
        return location;
    }

    @JsonDeserialize(using = StrictGeoJsonPointDeserializer.class)
    public void setLocation(GeoJsonPoint location) {
        this.locationProvided = true;
        this.suppliedLocation = location;
        this.location = location;
        if (location == null) {
            if (!this.latitudeProvided) {
                this.latitude = null;
            }
            if (!this.longitudeProvided) {
                this.longitude = null;
            }
            return;
        }
        if (!this.longitudeProvided) {
            this.longitude = location.getX();
        }
        if (!this.latitudeProvided) {
            this.latitude = location.getY();
        }
    }

    /**
     * Strict RFC 7946 GeoJSON Point deserializer so malformed location objects
     * (such as {x, y} without coordinates) fail with HTTP 400 instead of silently
     * deserializing to null and clearing a stored GeoJSON location.
     */
    public static final class StrictGeoJsonPointDeserializer extends JsonDeserializer<GeoJsonPoint> {
        @Override
        public GeoJsonPoint deserialize(JsonParser parser, DeserializationContext ctxt) throws java.io.IOException {
            JsonNode node = parser.getCodec().readTree(parser);
            if (node == null || node.isNull()) {
                return null;
            }
            if (!node.isObject()) {
                throw InvalidFormatException.from(parser,
                        "GeoJSON location must be an object with type 'Point' and [longitude, latitude] coordinates.",
                        node.asText(), GeoJsonPoint.class);
            }
            var fieldNames = node.fieldNames();
            while (fieldNames.hasNext()) {
                String name = fieldNames.next();
                if (!"type".equals(name) && !"coordinates".equals(name) && !"x".equals(name) && !"y".equals(name)) {
                    throw InvalidFormatException.from(parser,
                            "Unexpected field '" + name + "' in GeoJSON location.",
                            name, GeoJsonPoint.class);
                }
            }
            JsonNode typeNode = node.get("type");
            if (typeNode == null || !typeNode.isTextual() || !"Point".equals(typeNode.asText())) {
                throw InvalidFormatException.from(parser,
                        "GeoJSON location type must be 'Point'.",
                        typeNode == null ? null : typeNode.asText(), GeoJsonPoint.class);
            }
            JsonNode coordsNode = node.get("coordinates");
            if (coordsNode == null || !coordsNode.isArray() || coordsNode.size() != 2
                    || !coordsNode.get(0).isNumber() || !coordsNode.get(1).isNumber()) {
                throw InvalidFormatException.from(parser,
                        "GeoJSON location coordinates must be [longitude, latitude] numbers.",
                        coordsNode == null ? null : coordsNode.toString(), GeoJsonPoint.class);
            }
            double lng = coordsNode.get(0).doubleValue();
            double lat = coordsNode.get(1).doubleValue();
            if (!Double.isFinite(lng) || !Double.isFinite(lat)) {
                throw InvalidFormatException.from(parser,
                        "GeoJSON location coordinates must be finite numbers.",
                        coordsNode.toString(), GeoJsonPoint.class);
            }
            JsonNode xNode = node.get("x");
            JsonNode yNode = node.get("y");
            if ((xNode != null && !xNode.isNull()) || (yNode != null && !yNode.isNull())) {
                if (xNode == null || yNode == null || !xNode.isNumber() || !yNode.isNumber()) {
                    throw InvalidFormatException.from(parser,
                            "GeoJSON location x and y must both be numbers when provided.",
                            node.toString(), GeoJsonPoint.class);
                }
                double x = xNode.doubleValue();
                double y = yNode.doubleValue();
                if (!Double.isFinite(x) || !Double.isFinite(y)
                        || Double.compare(x == 0.0 ? 0.0 : x, lng == 0.0 ? 0.0 : lng) != 0
                        || Double.compare(y == 0.0 ? 0.0 : y, lat == 0.0 ? 0.0 : lat) != 0) {
                    throw InvalidFormatException.from(parser,
                            "GeoJSON location x/y must match coordinates [longitude, latitude].",
                            node.toString(), GeoJsonPoint.class);
                }
            }
            return new GeoJsonPoint(lng == 0.0 ? 0.0 : lng, lat == 0.0 ? 0.0 : lat);
        }
    }

    public Double getLatitude() {
        if (latitude != null) {
            return latitude;
        }
        if (location != null) {
            return location.getY();
        }
        return null;
    }

    public void setLatitude(Double latitude) {
        this.latitudeProvided = true;
        this.suppliedLatitude = latitude;
        this.latitude = latitude;
        if (this.latitude != null && this.longitude != null && !this.locationProvided) {
            this.location = new GeoJsonPoint(this.longitude, this.latitude);
        } else if (this.latitude == null && this.longitude == null && !this.locationProvided) {
            this.location = null;
        }
    }

    public Double getLongitude() {
        if (longitude != null) {
            return longitude;
        }
        if (location != null) {
            return location.getX();
        }
        return null;
    }

    public void setLongitude(Double longitude) {
        this.longitudeProvided = true;
        this.suppliedLongitude = longitude;
        this.longitude = longitude;
        if (this.latitude != null && this.longitude != null && !this.locationProvided) {
            this.location = new GeoJsonPoint(this.longitude, this.latitude);
        } else if (this.latitude == null && this.longitude == null && !this.locationProvided) {
            this.location = null;
        }
    }

    @JsonIgnore
    public boolean isLocationProvided() {
        return locationProvided;
    }

    @JsonIgnore
    public boolean isLatitudeProvided() {
        return latitudeProvided;
    }

    @JsonIgnore
    public boolean isLongitudeProvided() {
        return longitudeProvided;
    }

    @JsonIgnore
    public GeoJsonPoint getSuppliedLocation() {
        return suppliedLocation;
    }

    @JsonIgnore
    public Double getSuppliedLatitude() {
        return suppliedLatitude;
    }

    @JsonIgnore
    public Double getSuppliedLongitude() {
        return suppliedLongitude;
    }

    public String getPincode() {
        return pincode;
    }

    public void setPincode(String pincode) {
        this.pincode = pincode;
    }


    public String getLandmark() {
        return landmark;
    }

    public void setLandmark(String landmark) {
        this.landmark = landmark;
    }


  public Category getCategory() {
    return category;
}

public void setCategory(Category category) {
    this.category = category;
}

   public BigDecimal getRent() {
    return rent;
}

public void setRent(BigDecimal rent) {
    this.rent = rent;
}


  public BigDecimal getSecurityDeposit() {
    return securityDeposit;
}

public void setSecurityDeposit(BigDecimal securityDeposit) {
    this.securityDeposit = securityDeposit;
}

    public String getNoticePeriod() {
        return noticePeriod;
    }

    public void setNoticePeriod(String noticePeriod) {
        this.noticePeriod = noticePeriod;
    }


   public Gender getGender() {
    return gender;
}



public void setGender(Gender gender) {
    this.gender = gender;
}


   public RoomType getRoomType() {
    return roomType;
}

public void setRoomType(RoomType roomType) {
    this.roomType = roomType;
}

    public PropertyType getPropertyType() {
        return propertyType;
    }

    public void setPropertyType(PropertyType propertyType) {
        this.propertyType = propertyType;
    }

    public List<RoomPriceEntry> getRoomPricing() {
        return roomPricing;
    }

    public void setRoomPricing(List<RoomPriceEntry> roomPricing) {
        this.roomPricing = roomPricing == null ? new ArrayList<>() : new ArrayList<>(roomPricing);
    }

    public boolean isFeatured() {
        return isFeatured;
    }

    public void setFeatured(boolean featured) {
        this.isFeatured = featured;
    }

    public Instant getFeaturedUntil() {
        return featuredUntil;
    }

    public void setFeaturedUntil(Instant featuredUntil) {
        this.featuredUntil = featuredUntil;
    }

    public boolean isPublished() {
        return published;
    }

    public void setPublished(boolean published) {
        this.published = published;
    }

    public String getOwnerName() {
        return ownerName;
    }

    public void setOwnerName(String ownerName) {
        this.ownerName = ownerName;
    }

    public String getOwnerPhone() {
        return ownerPhone;
    }

    public void setOwnerPhone(String ownerPhone) {
        this.ownerPhone = ownerPhone;
    }

    public String getOwnerMaskedAadhaar() {
        return ownerMaskedAadhaar;
    }

    public void setOwnerMaskedAadhaar(String ownerMaskedAadhaar) {
        this.ownerMaskedAadhaar = ownerMaskedAadhaar;
    }

    public String getOwnerVerificationStatus() {
        return ownerVerificationStatus;
    }

    public void setOwnerVerificationStatus(String ownerVerificationStatus) {
        this.ownerVerificationStatus = ownerVerificationStatus;
    }

    public String getContactPhone() {
        return contactPhone;
    }

    public void setContactPhone(String contactPhone) {
        this.contactPhone = contactPhone;
    }

    public String getConfirmContactPhone() {
        return confirmContactPhone;
    }

    public void setConfirmContactPhone(String confirmContactPhone) {
        this.confirmContactPhone = confirmContactPhone;
    }

    public String getAadhaarNumber() {
        return aadhaarNumber;
    }

    public void setAadhaarNumber(String aadhaarNumber) {
        this.aadhaarNumber = aadhaarNumber;
    }

  

    /*
     * ============================================================
     * AMENITY GETTERS / SETTERS
     * ============================================================
     */

    public boolean isFoodAvailable() {
        return foodAvailable;
    }

    public void setFoodAvailable(boolean foodAvailable) {
        this.foodAvailable = foodAvailable;
    }


    public boolean isWifiAvailable() {
        return wifiAvailable;
    }

    public void setWifiAvailable(boolean wifiAvailable) {
        this.wifiAvailable = wifiAvailable;
    }


    public boolean isParkingAvailable() {
        return parkingAvailable;
    }

    public void setParkingAvailable(boolean parkingAvailable) {
        this.parkingAvailable = parkingAvailable;
    }


    public boolean isLaundryAvailable() {
        return laundryAvailable;
    }

    public void setLaundryAvailable(boolean laundryAvailable) {
        this.laundryAvailable = laundryAvailable;
    }


    public boolean isAcAvailable() {
        return acAvailable;
    }

    public void setAcAvailable(boolean acAvailable) {
        this.acAvailable = acAvailable;
    }


    public boolean isPowerBackup() {
        return powerBackup;
    }

    public void setPowerBackup(boolean powerBackup) {
        this.powerBackup = powerBackup;
    }


    /*
     * ============================================================
     * APPROVAL GETTER / SETTER
     * ============================================================
     */

  public ApprovalStatus getApprovalStatus() {
    return approvalStatus;
}

public void setApprovalStatus(ApprovalStatus approvalStatus) {
    this.approvalStatus = approvalStatus;
}


    /*
     * ============================================================
     * IMAGE GETTER / SETTER
     * ============================================================
     */

    public List<PGImage> getImages() {
        return images;
    }

    public void setImages(List<PGImage> images) {
        this.images = images;
    }



    
}
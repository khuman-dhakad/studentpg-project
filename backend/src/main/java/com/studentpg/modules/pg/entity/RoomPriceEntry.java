package com.studentpg.modules.pg.entity;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.Objects;

public class RoomPriceEntry {

    @NotNull(message = "Room type is required")
    private RoomType roomType;

    @NotNull(message = "Rent amount is required")
    @Positive(message = "Room rent must be greater than zero")
    private BigDecimal rent;

    public RoomPriceEntry() {
    }

    public RoomPriceEntry(RoomType roomType, BigDecimal rent) {
        this.roomType = roomType;
        this.rent = rent;
    }

    public RoomType getRoomType() {
        return roomType;
    }

    public void setRoomType(RoomType roomType) {
        this.roomType = roomType;
    }

    public BigDecimal getRent() {
        return rent;
    }

    public void setRent(BigDecimal rent) {
        this.rent = rent;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RoomPriceEntry that)) return false;
        return roomType == that.roomType
                && ((rent == null && that.rent == null)
                || (rent != null && that.rent != null && rent.compareTo(that.rent) == 0));
    }

    @Override
    public int hashCode() {
        return Objects.hash(roomType, rent == null ? null : rent.stripTrailingZeros());
    }
}

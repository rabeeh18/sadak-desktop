package com.sadak.desktop.model;

import java.time.LocalDate;

public class Driver {

    public long id;
    public Long userId;
    public String fullName;
    public String phone;
    public String licenseNumber;
    public LocalDate licenseExpiry;
    public long homeWarehouseId;
    public String homeWarehouseName;
    public String homeCity;
    public DriverStatus status = DriverStatus.AVAILABLE;

    public boolean licenseValidOn(LocalDate date) {
        return !licenseExpiry.isBefore(date);
    }
}

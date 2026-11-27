package com.sadak.desktop.model;

/** Someone using the app: a dispatcher, a warehouse desk or a driver. */
public class User {

    public long id;
    public String username;
    public String email;
    public String fullName;
    public Role role;
    public Long warehouseId;
    public String warehouseName;
    public Long driverId;

    public boolean isWarehouse() {
        return role == Role.WAREHOUSE;
    }
}

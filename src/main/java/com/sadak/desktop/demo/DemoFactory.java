package com.sadak.desktop.demo;

import com.sadak.desktop.dao.ShipmentDao;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.Warehouse;

import java.time.Instant;
import java.util.List;
import java.util.Random;

/** Makes believable parcels for the demo: a business in a real town, a street and a weight. */
public class DemoFactory {

    private final ShipmentDao shipments;
    private final Random random = new Random();

    public DemoFactory(ShipmentDao shipments) {
        this.shipments = shipments;
    }

    /** Must run inside a transaction. */
    public Shipment shipment(Warehouse origin, DemoData.TownSeed town, Instant deadline, Instant createdAt, int weightKg) {
        String business = pick(DemoData.BUSINESS_PREFIXES) + " " + pick(DemoData.BUSINESS_KINDS);
        String street = pick(DemoData.STREETS);
        double jitterLat = ((street.hashCode() & 0xff) - 128) / 128.0 * 0.006;
        double jitterLng = (((street.hashCode() >> 8) & 0xff) - 128) / 128.0 * 0.006;
        Shipment s = new Shipment();
        s.trackingNo = shipments.nextTrackingNo();
        s.originWarehouseId = origin.id;
        s.recipientName = pick(DemoData.DRIVER_NAMES).split(" ")[0] + " " + pick(DemoData.BUSINESS_PREFIXES);
        s.recipientPhone = "+91 98" + String.format("%08d", random.nextInt(99_999_999));
        s.destName = town.town() + " — " + business;
        s.destAddress = street + ", " + town.town() + ", Punjab " + town.pin();
        s.destPin = town.pin();
        s.destLat = town.lat() + jitterLat;
        s.destLng = town.lng() + jitterLng;
        s.weightKg = weightKg;
        s.deadline = deadline;
        s.createdAt = createdAt;
        shipments.insert(s);
        return s;
    }

    public int weight() {
        return 40 + random.nextInt(260);
    }

    public Random random() {
        return random;
    }

    private <T> T pick(List<T> list) {
        return list.get(random.nextInt(list.size()));
    }
}

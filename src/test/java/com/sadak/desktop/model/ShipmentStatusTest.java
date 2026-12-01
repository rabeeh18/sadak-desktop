package com.sadak.desktop.model;

import com.sadak.desktop.core.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShipmentStatusTest {

    @Test
    void normalLifeOfAParcel() {
        Shipment s = new Shipment();
        s.trackingNo = "FL4100001";
        s.transition(ShipmentStatus.PLANNED);
        s.transition(ShipmentStatus.OUT_FOR_DELIVERY);
        s.transition(ShipmentStatus.DELIVERED);
        assertEquals(ShipmentStatus.DELIVERED, s.status);
        assertTrue(s.status.isFinal());
    }

    @Test
    void aParcelNotOutForDeliveryCannotBeDelivered() {
        Shipment s = new Shipment();
        s.trackingNo = "FL4100002";
        BusinessException e = assertThrows(BusinessException.class, () -> s.transition(ShipmentStatus.DELIVERED));
        assertTrue(e.getMessage().contains("cannot go from"), e.getMessage());
        assertEquals(ShipmentStatus.CREATED, s.status, "a refused move leaves the parcel as it was");
    }

    @Test
    void failedParcelsGoBackToTheWarehouseToBeRebooked() {
        assertTrue(ShipmentStatus.FAILED.canMoveTo(ShipmentStatus.CREATED));
        assertFalse(ShipmentStatus.DELIVERED.canMoveTo(ShipmentStatus.CREATED));
        assertFalse(ShipmentStatus.CANCELLED.canMoveTo(ShipmentStatus.PLANNED));
    }
}

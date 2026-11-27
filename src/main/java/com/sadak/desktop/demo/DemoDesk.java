package com.sadak.desktop.demo;

import com.sadak.desktop.core.SimClock;
import com.sadak.desktop.dao.ComplaintDao;
import com.sadak.desktop.dao.ShipmentDao;
import com.sadak.desktop.dao.UserDao;
import com.sadak.desktop.dao.WarehouseDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.model.ComplaintCategory;
import com.sadak.desktop.model.Role;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.ShipmentStatus;
import com.sadak.desktop.model.User;
import com.sadak.desktop.model.Warehouse;
import com.sadak.desktop.service.CustomerHelpService;

import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.logging.Logger;

/** Desk phones and hours, a desk login per warehouse, and customers who leave notes and complain now and then. */
public class DemoDesk {

    private static final Logger log = Logger.getLogger(DemoDesk.class.getName());

    private static final Map<String, String> PHONES = Map.of(
        "LDH", "0161 240 1100", "JUC", "0181 222 4300", "ASR", "0183 256 7700",
        "PTA", "0175 230 1200", "BTI", "0164 221 5500", "MOH", "0172 466 0900");

    private static final Map<String, String> STAFF = Map.of(
        "LDH", "Navneet Sandhu", "JUC", "Ramandeep Kaur", "ASR", "Gurdeep Aulakh",
        "PTA", "Harleen Kaur", "BTI", "Manjit Brar", "MOH", "Sukhjinder Gill");

    private static final List<String> NOTES = List.of(
        "Shop shuts 1–2 pm for lunch. Please come before or after.",
        "Leave it with the chemist next door if we're closed.",
        "Call 10 minutes before. The gate is on the back lane.",
        "Use the side entrance, the front is being repaired.",
        "Ask for Rajinder at the counter.",
        "Heavy item, please bring it to the godown at the back.",
        "Deliver after 4 pm please.");

    private record Problem(ComplaintCategory category, String message) {
    }

    private static final List<Problem> PROBLEMS = List.of(
        new Problem(ComplaintCategory.LATE, "Was promised by the afternoon, we need it for a function this evening."),
        new Problem(ComplaintCategory.LATE, "The time keeps moving later. Will it come today?"),
        new Problem(ComplaintCategory.WRONG_ADDRESS, "The address on the label is our old shop. Please bring it to the new one on Railway Road."),
        new Problem(ComplaintCategory.OTHER, "Can the driver collect a return parcel when he comes?"),
        new Problem(ComplaintCategory.DRIVER, "Driver called and was rude when I asked him to wait two minutes."));

    private final WarehouseDao warehouses;
    private final UserDao users;
    private final ShipmentDao shipments;
    private final ComplaintDao complaints;
    private final CustomerHelpService help;
    private final SimClock clock;
    private final Random random = new Random();

    public DemoDesk(WarehouseDao warehouses, UserDao users, ShipmentDao shipments, ComplaintDao complaints,
                    CustomerHelpService help, SimClock clock) {
        this.warehouses = warehouses;
        this.users = users;
        this.shipments = shipments;
        this.complaints = complaints;
        this.help = help;
        this.clock = clock;
    }

    public void setUp() {
        Db.tx(() -> {
            for (Warehouse w : warehouses.all()) {
                if (w.deskPhone == null && PHONES.containsKey(w.code)) {
                    boolean hub = w.code.equals("MOH") || w.code.equals("LDH");
                    w.deskPhone = PHONES.get(w.code);
                    w.deskOpens = LocalTime.of(hub ? 8 : 9, 0);
                    w.deskCloses = LocalTime.of(hub ? 20 : 19, 0);
                    warehouses.update(w);
                }
            }
        });
        boolean first = Db.read(() -> complaints.countOpen(null) == 0 && complaints.forWarehouse(null, 1).isEmpty());
        if (first) {
            customerActivity(true);
            customerActivity(false);
            customerActivity(false);
        }
    }

    /** The desk account of a warehouse, created on first use. */
    public User accountFor(long warehouseId) {
        return Db.tx(() -> users.firstForWarehouse(warehouseId).orElseGet(() -> {
            Warehouse w = warehouses.get(warehouseId);
            User u = new User();
            u.username = "warehouse-" + w.code.toLowerCase();
            u.email = u.username + "@sadak.example";
            u.fullName = STAFF.getOrDefault(w.code, w.city + " desk");
            u.role = Role.WAREHOUSE;
            u.warehouseId = w.id;
            users.insert(u);
            return users.find(u.id).orElseThrow();
        }));
    }

    public void tick() {
        if (clock.paused()) {
            return;
        }
        int roll = random.nextInt(10);
        if (roll < 2) {
            customerActivity(true);
        } else if (roll < 5) {
            customerActivity(false);
        }
    }

    private void customerActivity(boolean complaint) {
        try {
            List<Shipment> out = Db.read(() -> shipments.byStatus(ShipmentStatus.OUT_FOR_DELIVERY));
            if (out.isEmpty()) {
                return;
            }
            Shipment s = out.get(random.nextInt(out.size()));
            if (complaint) {
                if (Db.read(() -> complaints.countOpen(null)) >= 4) {
                    return;
                }
                Problem p = PROBLEMS.get(random.nextInt(PROBLEMS.size()));
                String phone = "9" + (100_000_000L + (long) (random.nextDouble() * 899_999_999L));
                help.file(s.id, p.category(), p.message(), phone);
            } else if (s.customerNote == null) {
                help.leaveNote(s.id, NOTES.get(random.nextInt(NOTES.size())));
            }
        } catch (RuntimeException e) {
            log.fine("Demo customer activity skipped: " + e.getMessage());
        }
    }
}

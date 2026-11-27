package com.sadak.desktop.ui.screens;

import com.sadak.desktop.SadakApp;
import com.sadak.desktop.core.BusinessException;
import com.sadak.desktop.core.Fmt;
import com.sadak.desktop.core.Polyline;
import com.sadak.desktop.dao.LogDao;
import com.sadak.desktop.db.Db;
import com.sadak.desktop.live.LiveTrip;
import com.sadak.desktop.model.Complaint;
import com.sadak.desktop.model.ComplaintCategory;
import com.sadak.desktop.model.Shipment;
import com.sadak.desktop.model.ShipmentStatus;
import com.sadak.desktop.model.TripStop;
import com.sadak.desktop.model.Warehouse;
import com.sadak.desktop.ui.Brand;
import com.sadak.desktop.ui.Icons;
import com.sadak.desktop.ui.MapView;
import com.sadak.desktop.ui.Screen;
import com.sadak.desktop.ui.Theme;
import com.sadak.desktop.ui.Ui;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The customer's tracking page: status, ETA, progress steps, a privacy-safe map, and help (a note for the
 * driver, the desk phone, or a complaint that goes to the warehouse desk).
 */
public class TrackScreen extends Screen {

    private static final double PRIVACY_GAP_M = 800;

    private final String trackingNo;
    private final String pin;
    private final StackPane body = new StackPane();
    private final TextField number = new TextField();
    private final TextField pinField = new TextField();
    private MapView map;
    private String flashOk;
    private String flashError;
    private String openHelp;

    public TrackScreen(String trackingNo, String pin) {
        this.trackingNo = trackingNo;
        this.pin = pin;
    }

    @Override
    public Node build() {
        number.setText(trackingNo);
        pinField.setText(pin);
        number.setPromptText("FL4100123");
        pinField.setPromptText("142001");
        number.setPrefWidth(150);
        pinField.setPrefWidth(96);
        Button track = Ui.btn("Track", null, () -> SadakApp.track(number.getText().trim().toUpperCase(), pinField.getText().trim()), "btn-blue");
        pinField.setOnAction(e -> track.fire());
        VBox brandText = new VBox(0, new javafx.scene.text.TextFlow(Brand.spaced("SADAK", 15)), Ui.small("Track a shipment"));
        HBox brand = new HBox(10, Brand.gurmukhi(30), brandText);
        brand.setAlignment(Pos.CENTER_LEFT);
        Label signIn = Ui.link("Staff sign-in", SadakApp::showLogin);
        HBox top = new HBox(16, brand, Ui.grow(), number, pinField, track, signIn);
        top.setAlignment(Pos.CENTER_LEFT);
        top.setStyle("-fx-padding: 14 22 14 22; -fx-border-color: transparent transparent -rule transparent; -fx-border-width: 0 0 3 0;");
        VBox sheet = new VBox(top, body);
        sheet.getStyleClass().add("trk-sheet");
        sheet.setMaxWidth(1060);
        map = new MapView(true, true);
        map.setMinHeight(330);
        map.setPrefHeight(330);
        body.getChildren().setAll(Ui.empty(null, "Looking it up…"));
        load();
        StackPane center = new StackPane(sheet);
        center.setAlignment(Pos.TOP_CENTER);
        center.setStyle("-fx-padding: 24 16 32 16; -fx-background-color: -ground;");
        ScrollPane sp = new ScrollPane(center);
        sp.setFitToWidth(true);
        sp.getStyleClass().add("page-scroll");
        every(30, this::load);
        return sp;
    }

    private record Data(Shipment s, Warehouse w, List<LogDao.StatusChange> events, Complaint complaint, TripStop stop,
                        Map<String, Object> mapInfo, Long stopsBefore) {
    }

    private void load() {
        Ui.load(() -> Db.read(() -> {
            Optional<Shipment> found = app.shipmentDao.byTracking(trackingNo).filter(x -> x.destPin.equals(pin));
            if (found.isEmpty()) {
                return null;
            }
            Shipment s = found.get();
            Warehouse w = app.warehouseDao.get(s.originWarehouseId);
            Complaint complaint = app.complaintDao.forShipment(s.id).stream().findFirst().orElse(null);
            TripStop stop = s.stopId == null ? null : app.tripDao.findStop(s.stopId).orElse(null);
            Map<String, Object> mapInfo = null;
            Long before = null;
            if (s.status == ShipmentStatus.OUT_FOR_DELIVERY && s.tripId != null) {
                Optional<LiveTrip> lt = app.live.find(s.tripId);
                if (lt.isPresent()) {
                    LiveTrip t = lt.get();
                    synchronized (t) {
                        if (t.position() != null) {
                            mapInfo = new HashMap<>();
                            mapInfo.put("area", Map.of("lat", Math.round(t.position().lat() * 100) / 100.0,
                                "lng", Math.round(t.position().lng() * 100) / 100.0, "label", "Your truck is somewhere in here"));
                            mapInfo.put("you", Map.of("lat", s.destLat, "lng", s.destLng));
                            List<LiveTrip.OpenStop> open = t.openStops();
                            before = open.stream().takeWhile(o -> o.stopId != s.stopId).count();
                            double target = open.stream().filter(o -> o.stopId == s.stopId).mapToDouble(o -> o.distanceAlong)
                                .findFirst().orElse(t.route.length());
                            double at = t.progress();
                            if (target - at > PRIVACY_GAP_M) {
                                mapInfo.put("todo", Polyline.encode(t.route.between(at + PRIVACY_GAP_M, target)));
                            }
                        }
                    }
                }
            }
            return new Data(s, w, app.logDao.historyOf(LogDao.SHIPMENT, s.id), complaint, stop, mapInfo, before);
        }), d -> {
            if (d == null) {
                VBox start = new VBox(12, Ui.label("Where's my parcel?", "page-title"),
                    Ui.flash("We could not find a shipment with that tracking number and PIN code.", false),
                    Ui.wrap("Enter the tracking number from your receipt and the PIN code of the delivery address.", "muted"));
                start.setStyle("-fx-padding: 32 22 32 22;");
                start.setMaxWidth(440);
                body.getChildren().setAll(start);
            } else {
                render(d);
            }
        });
    }

    private void render(Data d) {
        Shipment s = d.s();
        Warehouse w = d.w();
        Instant now = app.clock.now();
        ShipmentStatus st = s.status;
        String town = s.destName.split(" — ")[0];
        Instant eta = d.stop() != null && (st == ShipmentStatus.OUT_FOR_DELIVERY || st == ShipmentStatus.PLANNED) ? d.stop().eta : null;
        Instant compare = st == ShipmentStatus.DELIVERED ? s.deliveredAt : eta;
        long late = compare == null ? 0 : Math.max(0, Duration.between(s.deadline, compare).toMinutes());

        VBox left = new VBox(4);
        left.setStyle("-fx-padding: 22;");
        left.getChildren().add(Ui.small(s.trackingNo + " · from " + w.city));
        String status = switch (st) {
            case CREATED -> "Booked";
            case PLANNED -> "Leaves the warehouse soon";
            case OUT_FOR_DELIVERY -> "Out for delivery";
            case DELIVERED -> "Delivered";
            case FAILED -> "Not delivered this time";
            case CANCELLED -> "Cancelled";
        };
        left.getChildren().add(Ui.label(status, "trk-status"));
        if (eta != null && st == ShipmentStatus.OUT_FOR_DELIVERY) {
            HBox e = new HBox(10, Ui.muted("Arriving around"), Ui.label(Fmt.time(eta), "trk-eta", "figure"));
            e.setAlignment(Pos.BASELINE_LEFT);
            left.getChildren().add(e);
        }
        if (st == ShipmentStatus.DELIVERED) {
            HBox e = new HBox(10, Ui.muted("Delivered at"), Ui.label(Fmt.time(s.deliveredAt), "trk-eta", "figure"));
            e.setAlignment(Pos.BASELINE_LEFT);
            left.getChildren().addAll(e, pill(late > 0 ? "Delivered " + late + " min late" : "Delivered on time", late > 0 ? "pill-bad" : "pill-ok"));
        }
        if (st == ShipmentStatus.CREATED || st == ShipmentStatus.PLANNED || st == ShipmentStatus.OUT_FOR_DELIVERY) {
            left.getChildren().add(pill(late > 0 ? "About " + late + " min late · due by " + Fmt.when(s.deadline) : "On time · due by " + Fmt.when(s.deadline),
                late > 0 ? "pill-bad" : "pill-ok"));
        }
        if (st == ShipmentStatus.FAILED || st == ShipmentStatus.CANCELLED) {
            left.getChildren().add(pill("Was due by " + Fmt.when(s.deadline), "pill-ink"));
        }
        StringBuilder sub = new StringBuilder();
        switch (st) {
            case CREATED -> sub.append("It's waiting at the warehouse to be put on a truck.");
            case PLANNED -> sub.append("It has a truck and a driver, and leaves ").append(w.city).append(" shortly.");
            case OUT_FOR_DELIVERY -> {
                if (d.stopsBefore() != null) {
                    sub.append(d.stopsBefore() == 0 ? "Yours is the next stop. " : d.stopsBefore() + " stop" + (d.stopsBefore() == 1 ? "" : "s") + " before yours. ");
                }
                if (eta != null) {
                    long in = Duration.between(now, eta).toMinutes();
                    if (in > 0) {
                        sub.append("About ").append(in >= 60 ? in / 60 + " h " + in % 60 + " min" : in + " min").append(" to go.");
                    }
                }
            }
            case DELIVERED -> sub.append("Signed for at the address.");
            case FAILED -> sub.append("The driver couldn't deliver it").append(s.failureReason != null ? ": " + s.failureReason.toLowerCase() : "")
                .append(". The warehouse will arrange another attempt.");
            case CANCELLED -> sub.append("The sender cancelled this shipment.");
        }
        if (s.attempts > 0 && (st == ShipmentStatus.CREATED || st == ShipmentStatus.PLANNED || st == ShipmentStatus.OUT_FOR_DELIVERY)) {
            sub.append(" This is attempt ").append(s.attempts + 1).append('.');
        }
        Label subLabel = Ui.wrap(sub.toString(), "ink-2");
        subLabel.setStyle("-fx-padding: 8 0 0 0;");
        left.getChildren().addAll(subLabel, steps(s, d.events()), Ui.facts("To", town + " · " + s.destPin, "From", w.name,
            "Due by", Fmt.dateTime(s.deadline), "Your note", s.customerNote == null ? "—" : "“" + s.customerNote + "”"));

        VBox right = new VBox(6);
        right.setStyle("-fx-padding: 22; -fx-border-color: transparent transparent transparent -rule-soft; -fx-border-width: 0 0 0 1;");
        if (d.mapInfo() != null) {
            map.call("track", d.mapInfo());
            HBox legend = new HBox(14, Ui.small("◯ Your truck is somewhere in here"), Ui.small("- - Road to your address"), Ui.label("★ You", "text-blue"));
            right.getChildren().addAll(map, legend, Ui.wrap("The truck's exact position isn't shown publicly. Other customers' stops aren't marked.", "small", "muted"));
        } else {
            VBox none = Ui.empty(null, st == ShipmentStatus.DELIVERED ? "Delivered to " + town + " · " + s.destPin + "."
                : st == ShipmentStatus.OUT_FOR_DELIVERY ? "The truck's position will show here as soon as it reports in."
                : "The map appears once the truck leaves " + w.city + ".");
            none.setStyle("-fx-background-color: -paper-2; -fx-border-color: -rule-soft; -fx-border-style: dashed; -fx-min-height: 220;");
            right.getChildren().add(none);
        }
        GridPane cols = new GridPane();
        ColumnConstraints c = new ColumnConstraints();
        c.setPercentWidth(50);
        cols.getColumnConstraints().addAll(c, c);
        cols.addRow(0, left, right);
        GridPane.setValignment(left, javafx.geometry.VPos.TOP);
        GridPane.setValignment(right, javafx.geometry.VPos.TOP);
        body.getChildren().setAll(new VBox(cols, help(d)));
    }

    private static Label pill(String text, String tone) {
        Label l = Ui.label(text, "pill", tone);
        Circle dot = new Circle(3.5);
        dot.setFill(tone.equals("pill-ok") ? Theme.FOREST : tone.equals("pill-bad") ? Theme.ROAD : Theme.INK_2);
        l.setGraphic(dot);
        l.setMinWidth(Region.USE_PREF_SIZE);
        HBox.setHgrow(l, Priority.NEVER);
        l.setMaxWidth(Region.USE_PREF_SIZE);
        return l;
    }

    /** Booked → Planned → On the way → Delivered (or Not delivered / Cancelled). */
    private Node steps(Shipment s, List<LogDao.StatusChange> events) {
        ShipmentStatus st = s.status;
        int reached = switch (st) {
            case CREATED -> 0;
            case PLANNED -> 1;
            case OUT_FOR_DELIVERY -> 2;
            default -> 3;
        };
        String[][] steps = {
            {"Booked", Fmt.when(s.createdAt), reached == 0 ? "now" : "done"},
            {"Planned", Fmt.when(latest(events, "PLANNED")), reached == 1 ? "now" : reached > 1 && st != ShipmentStatus.CANCELLED ? "done" : "todo"},
            {"On the way", Fmt.when(latest(events, "OUT_FOR_DELIVERY")), reached == 2 ? "now" : reached > 2 && st != ShipmentStatus.CANCELLED ? "done" : "todo"},
            st == ShipmentStatus.FAILED ? new String[] {"Not delivered", Fmt.when(latest(events, "FAILED")), "bad"}
                : st == ShipmentStatus.CANCELLED ? new String[] {"Cancelled", Fmt.when(latest(events, "CANCELLED")), "bad"}
                : new String[] {"Delivered", Fmt.when(s.deliveredAt), st == ShipmentStatus.DELIVERED ? "done" : "todo"}};
        GridPane g = new GridPane();
        for (int i = 0; i < 4; i++) {
            ColumnConstraints c = new ColumnConstraints();
            c.setPercentWidth(25);
            g.getColumnConstraints().add(c);
            String state = steps[i][2];
            Region bar = new Region();
            bar.setMinHeight(3);
            bar.setMaxHeight(3);
            bar.setStyle("-fx-background-color: " + switch (state) {
                case "done" -> "-ink";
                case "bad" -> "-road";
                case "now" -> "linear-gradient(to right, -ink 50%, -rule-faint 50%)";
                default -> "-rule-faint";
            } + ";");
            Circle dot = new Circle(7.5);
            dot.setStrokeWidth(3);
            switch (state) {
                case "done" -> {
                    dot.setFill(Theme.INK);
                    dot.setStroke(Theme.INK);
                }
                case "now" -> {
                    dot.setFill(Theme.BLUE);
                    dot.setStroke(Theme.BLUE);
                }
                case "bad" -> {
                    dot.setFill(Theme.ROAD);
                    dot.setStroke(Theme.ROAD);
                }
                default -> {
                    dot.setFill(Theme.PAPER);
                    dot.setStroke(Theme.RULE_SOFT);
                }
            }
            StackPane track = new StackPane(bar, dot);
            StackPane.setAlignment(dot, Pos.CENTER_LEFT);
            VBox cell = new VBox(6, track, Ui.label(steps[i][0], "strong"), Ui.small(steps[i][1]));
            cell.setStyle("-fx-padding: 0 6 0 0;");
            g.add(cell, i, 0);
        }
        g.setStyle("-fx-padding: 22 0 16 0;");
        return g;
    }

    private static Instant latest(List<LogDao.StatusChange> events, String to) {
        Instant at = null;
        for (LogDao.StatusChange e : events) {
            if (to.equals(e.to()) && (at == null || e.at().isAfter(at))) {
                at = e.at();
            }
        }
        return at;
    }

    // ---------------------------------------------------------------- help

    private Node help(Data d) {
        Shipment s = d.s();
        Warehouse w = d.w();
        VBox box = new VBox(8, Ui.label("Need help with this delivery?", "h2"),
            Ui.wrap("Pick what fits. Notes go to the driver's phone; problems go to the warehouse desk.", "muted"));
        box.setStyle("-fx-padding: 22; -fx-border-color: -rule transparent transparent transparent; -fx-border-width: 3 0 0 0;");
        if (flashOk != null) {
            box.getChildren().add(Ui.flash(flashOk, true));
        }
        if (flashError != null) {
            box.getChildren().add(Ui.flash(flashError, false));
        }
        if (d.complaint() != null) {
            box.getChildren().add(complaintStatus(d.complaint(), w));
        }
        boolean active = s.status != ShipmentStatus.DELIVERED && s.status != ShipmentStatus.CANCELLED && s.status != ShipmentStatus.FAILED;
        StackPane panel = new StackPane();
        VBox noteOpt = option("file-text", s.customerNote != null ? "Change your note for the driver" : "Leave a note for the driver",
            "\"Leave it with the shop next door\", \"Call when you reach the gate\"");
        VBox callOpt = option("phone", "Call the " + w.city + " desk",
            w.deskPhone != null ? w.deskPhone + " · " + hours(w) + ". They can reach the driver." : "They can reach the driver.");
        VBox problemOpt = option("triangle-alert", "Report a problem", "Late, damaged, not received, wrong address…");
        GridPane opts = new GridPane();
        opts.setHgap(12);
        ColumnConstraints c = new ColumnConstraints();
        c.setPercentWidth(33.3);
        opts.getColumnConstraints().addAll(c, c, c);
        opts.addRow(0, active ? noteOpt : disabled(noteOpt), callOpt, problemOpt);
        Runnable[] show = new Runnable[3];
        show[0] = () -> select(opts, noteOpt, panel, notePanel(s));
        show[1] = () -> select(opts, callOpt, panel, callPanel(w));
        show[2] = () -> select(opts, problemOpt, panel, problemPanel(s, w));
        if (active) {
            noteOpt.setOnMouseClicked(e -> show[0].run());
        }
        callOpt.setOnMouseClicked(e -> show[1].run());
        problemOpt.setOnMouseClicked(e -> show[2].run());
        box.getChildren().addAll(opts, panel);
        if ("note".equals(openHelp) && active) {
            show[0].run();
        } else if ("problem".equals(openHelp)) {
            show[2].run();
        }
        flashOk = null;
        flashError = null;
        return box;
    }

    private static String hours(Warehouse w) {
        if (w.deskOpens == null || w.deskCloses == null) {
            return "";
        }
        return hour(w.deskOpens) + " – " + hour(w.deskCloses);
    }

    private static String hour(LocalTime t) {
        int h = t.getHour() % 12 == 0 ? 12 : t.getHour() % 12;
        return h + (t.getMinute() == 0 ? "" : String.format(":%02d", t.getMinute())) + (t.getHour() < 12 ? " am" : " pm");
    }

    private static VBox option(String icon, String title, String text) {
        VBox v = new VBox(4, Icons.of(icon, 22, Theme.BLUE), Ui.label(title, "strong"), Ui.wrap(text, "small", "muted"));
        v.getStyleClass().add("trk-opt");
        v.setMaxHeight(Double.MAX_VALUE);
        return v;
    }

    private static VBox disabled(VBox v) {
        v.setOpacity(0.5);
        v.setStyle("-fx-cursor: default;");
        return v;
    }

    private void select(GridPane opts, VBox on, StackPane panel, Node content) {
        opts.getChildren().forEach(n -> n.getStyleClass().remove("on"));
        on.getStyleClass().add("on");
        panel.getChildren().setAll(content);
    }

    private Node notePanel(Shipment s) {
        TextArea note = new TextArea(s.customerNote == null ? "" : s.customerNote);
        note.setPromptText("Leave it with the chemist next door if we're closed");
        note.setPrefRowCount(3);
        note.setWrapText(true);
        Button save = Ui.btn("Save note", null, () -> help("note", () -> app.help.leaveNote(s.id, note.getText()),
            note.getText().isBlank() ? "Note removed." : "Your note is with the driver. You can change it until delivery."), "btn-primary");
        VBox v = new VBox(10, Ui.label("Your note for the driver", "field-label"), note, Ui.small("Up to 200 characters. Leave empty to remove it."), save);
        v.getStyleClass().add("trk-panel");
        return v;
    }

    private Node callPanel(Warehouse w) {
        VBox v = new VBox(6, Ui.label("Call the " + w.city + " desk", "field-label"),
            Ui.label(w.deskPhone == null ? "No phone listed" : w.deskPhone, "trk-phone"),
            Ui.small(w.deskOpenAt(LocalTime.ofInstant(app.clock.now(), Fmt.ZONE)) ? "Open now · " + hours(w) : "Closed now · opens " + (w.deskOpens == null ? "—" : hour(w.deskOpens))));
        v.getStyleClass().add("trk-panel");
        return v;
    }

    private Node problemPanel(Shipment s, Warehouse w) {
        ToggleGroup group = new ToggleGroup();
        FlowPane chips = new FlowPane(6, 6);
        for (ComplaintCategory cat : ComplaintCategory.values()) {
            ToggleButton chip = new ToggleButton(cat.label());
            chip.getStyleClass().setAll("chip");
            chip.setToggleGroup(group);
            chip.setUserData(cat);
            chips.getChildren().add(chip);
        }
        TextArea message = new TextArea();
        message.setPromptText("Tell us a little about what went wrong");
        message.setPrefRowCount(3);
        message.setWrapText(true);
        TextField phone = new TextField();
        phone.setPromptText("98765 43210");
        Button send = Ui.btn("Send to the " + w.city + " desk", null, () -> {
            ComplaintCategory cat = group.getSelectedToggle() == null ? null : (ComplaintCategory) group.getSelectedToggle().getUserData();
            help("problem", () -> {
                Complaint c = app.help.file(s.id, cat, message.getText(), phone.getText());
                flashOk = "Complaint " + c.code + " received. The " + w.city + " desk will call you back"
                    + (w.deskOpenAt(LocalTime.ofInstant(app.clock.now(), Fmt.ZONE)) ? " soon." : " when it opens.");
            }, null);
        }, "btn-primary");
        VBox v = new VBox(10, Ui.label("What went wrong?", "field-label"), chips, message, Ui.field("A phone number we can call you back on", phone, null), send);
        v.getStyleClass().add("trk-panel");
        return v;
    }

    private void help(String which, Runnable action, String ok) {
        openHelp = which;
        Ui.load(() -> {
            try {
                action.run();
                if (ok != null) {
                    flashOk = ok;
                }
            } catch (BusinessException e) {
                flashError = e.getMessage();
            }
            return true;
        }, x -> load());
    }

    private Node complaintStatus(Complaint c, Warehouse w) {
        VBox v = new VBox(6, Ui.label("Complaint " + c.code + " · " + c.category.label(), "strong"));
        String[][] steps = {
            {"Received", Fmt.when(c.createdAt), "done"},
            {"Being looked at", c.takenAt != null ? Fmt.when(c.takenAt) + " · by the " + w.city + " desk" : "", c.takenAt != null ? (c.resolvedAt != null ? "done" : "now") : "todo"},
            {"Resolved", c.resolvedAt != null ? Fmt.when(c.resolvedAt) : "", c.resolvedAt != null ? "done" : "todo"}};
        for (String[] s : steps) {
            Circle dot = new Circle(6);
            dot.setStrokeWidth(2);
            dot.setFill(s[2].equals("done") ? Theme.INK : s[2].equals("now") ? Theme.BLUE : Theme.PAPER);
            dot.setStroke(s[2].equals("todo") ? Theme.RULE_SOFT : s[2].equals("now") ? Theme.BLUE : Theme.INK);
            HBox row = new HBox(10, dot, Ui.label(s[0], s[2].equals("todo") ? "muted" : "strong"), Ui.small(s[1]));
            row.setAlignment(Pos.CENTER_LEFT);
            v.getChildren().add(row);
        }
        if (c.reply != null) {
            Label reply = Ui.wrap("“" + c.reply + "”");
            reply.getStyleClass().add("trk-reply");
            v.getChildren().add(reply);
        }
        if (c.isOpen()) {
            v.getChildren().add(Ui.small("We'll call you on " + c.maskedPhone() + "."));
        }
        v.setStyle("-fx-border-color: -rule-soft; -fx-background-color: -paper-2; -fx-padding: 14 16 14 16;");
        return v;
    }
}

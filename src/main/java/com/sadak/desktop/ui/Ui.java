package com.sadak.desktop.ui;

import com.sadak.desktop.core.BusinessException;
import com.sadak.desktop.db.DataException;
import com.sadak.desktop.model.IncidentStatus;
import com.sadak.desktop.model.RiskBand;
import com.sadak.desktop.model.ShipmentStatus;
import com.sadak.desktop.model.StopStatus;
import com.sadak.desktop.model.TripStatus;
import com.sadak.desktop.model.VehicleStatus;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.scene.shape.SVGPath;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Small builders for the recurring pieces of the screens, so every screen looks like the web edition. */
public final class Ui {

    private static final Logger log = Logger.getLogger(Ui.class.getName());

    /** Database work never runs on the JavaFX thread; it runs here and the result comes back with runLater. */
    private static final ExecutorService WORKERS = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "sadak-ui-worker");
        t.setDaemon(true);
        return t;
    });

    private static Consumer<String[]> toaster = t -> { };

    private Ui() {
    }

    public static void useToaster(Consumer<String[]> t) {
        toaster = t;
    }

    // ---------------------------------------------------------------- background work

    /** Loads data off the UI thread, then shows it. */
    public static <T> void load(Supplier<T> work, Consumer<T> show) {
        WORKERS.submit(() -> {
            try {
                T value = work.get();
                Platform.runLater(() -> show.accept(value));
            } catch (RuntimeException e) {
                boolean rule = e instanceof BusinessException;
                if (!rule) {
                    log.log(Level.WARNING, "Loading failed", e);
                }
                Platform.runLater(() -> toast(rule ? "Could not do that" : "Could not load", message(e), "HIGH"));
            }
        });
    }

    /** Runs a user action off the UI thread; reports the outcome as a toast and refreshes on success. */
    public static void act(Runnable action, String okTitle, Runnable after) {
        actWith(() -> {
            action.run();
            return okTitle;
        }, after);
    }

    /** As {@link #act}, where the action returns the message to show. */
    public static void actWith(Supplier<String> action, Runnable after) {
        WORKERS.submit(() -> {
            try {
                String ok = action.get();
                Platform.runLater(() -> {
                    if (ok != null) {
                        toast("Done", ok, null);
                    }
                    if (after != null) {
                        after.run();
                    }
                });
            } catch (RuntimeException e) {
                if (!(e instanceof BusinessException)) {
                    log.log(Level.WARNING, "Action failed", e);
                }
                Platform.runLater(() -> toast("Could not do that", message(e), "HIGH"));
            }
        });
    }

    public static String message(Throwable e) {
        if (e instanceof BusinessException) {
            return e.getMessage();
        }
        if (e instanceof DataException de) {
            return switch (de.kind()) {
                case DUPLICATE_KEY -> "That already exists";
                case OPTIMISTIC_LOCK -> "Someone else changed this at the same time. Try again.";
                case CONSTRAINT -> "The database refused the change: " + de.getMessage();
                default -> "Database error: " + de.getMessage();
            };
        }
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    public static void toast(String title, String body, String severity) {
        toaster.accept(new String[] {title, body, severity});
    }

    // ---------------------------------------------------------------- text

    public static Label label(String text, String... styles) {
        Label l = new Label(text == null ? "—" : text);
        l.getStyleClass().addAll(styles);
        return l;
    }

    public static Label wrap(String text, String... styles) {
        Label l = label(text, styles);
        l.setWrapText(true);
        l.setMinHeight(Region.USE_PREF_SIZE);
        return l;
    }

    public static Label muted(String text) {
        return label(text, "muted");
    }

    public static Label small(String text) {
        return label(text, "muted", "small");
    }

    public static Label caps(String text) {
        return label(text.toUpperCase(), "caps");
    }

    public static Label figure(String text, double size) {
        Label l = label(text, "figure");
        l.setStyle("-fx-font-size: " + size + "px;");
        return l;
    }

    public static Label link(String text, Runnable onClick) {
        Label l = label(text, "link");
        l.setOnMouseClicked(e -> onClick.run());
        return l;
    }

    public static Region grow() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        VBox.setVgrow(r, Priority.ALWAYS);
        return r;
    }

    public static HBox row(double spacing, Node... nodes) {
        HBox h = new HBox(spacing, nodes);
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    public static VBox col(double spacing, Node... nodes) {
        return new VBox(spacing, nodes);
    }

    // ---------------------------------------------------------------- buttons

    public static Button btn(String text, String icon, Runnable onClick, String... styles) {
        Button b = new Button(text);
        b.getStyleClass().setAll("btn");
        b.getStyleClass().addAll(styles);
        if (icon != null) {
            boolean light = List.of(styles).stream().anyMatch(s -> s.equals("btn-primary") || s.equals("btn-blue") || s.equals("btn-fix"));
            boolean red = List.of(styles).contains("btn-danger");
            b.setGraphic(Icons.of(icon, 15, light ? Theme.PAPER : red ? Theme.ROAD : Theme.INK));
        }
        if (onClick != null) {
            b.setOnAction(e -> onClick.run());
        }
        return b;
    }

    public static Button iconBtn(String icon, String tip, Runnable onClick) {
        Button b = new Button();
        b.getStyleClass().setAll("iconbtn");
        b.setGraphic(Icons.of(icon, 18, Theme.INK_2));
        b.setTooltip(new Tooltip(tip));
        b.setOnAction(e -> onClick.run());
        return b;
    }

    // ---------------------------------------------------------------- tags and lights

    public static Label tag(String text, String tone) {
        Label l = label(text, "tag", "tag-" + tone);
        l.setMinWidth(Region.USE_PREF_SIZE);
        return l;
    }

    /** A trip's light: On track, Watch or Needs action, with the risk points as a tooltip. */
    public static Label light(String band, int score) {
        RiskBand b = band == null ? RiskBand.LOW : RiskBand.valueOf(band.equals("CRITICAL") ? "HIGH" : band);
        Label l = label(b.label(), "light", "band-" + b.name());
        Circle dot = new Circle(4);
        dot.setFill(b == RiskBand.LOW ? Theme.FOREST : b == RiskBand.MEDIUM ? Theme.OCHRE : Theme.ROAD);
        l.setGraphic(dot);
        l.setMinWidth(Region.USE_PREF_SIZE);
        l.setTooltip(new Tooltip("Risk points " + score));
        return l;
    }

    public static Label light(RiskBand band, int score) {
        return light(band.name(), score);
    }

    public static Label tripStatus(TripStatus s) {
        return tag(s.label(), switch (s) {
            case IN_PROGRESS -> "blue";
            case COMPLETED -> "green";
            case CANCELLED -> "ink";
            case PLANNED -> "ochre";
        });
    }

    public static Label incidentStatus(IncidentStatus s) {
        return tag(s.label(), switch (s) {
            case RESOLVED -> "green";
            case DETECTED -> "red";
            case IN_PROGRESS -> "ochre";
        });
    }

    public static Label shipmentStatus(ShipmentStatus s) {
        return tag(s.label(), switch (s) {
            case DELIVERED -> "green";
            case FAILED -> "red";
            case OUT_FOR_DELIVERY -> "blue";
            case CANCELLED -> "ink";
            default -> "ochre";
        });
    }

    public static Label vehicleStatus(VehicleStatus s) {
        return tag(s.label(), switch (s) {
            case AVAILABLE -> "green";
            case ON_TRIP -> "blue";
            case BROKEN_DOWN -> "red";
            default -> "ochre";
        });
    }

    public static Label stopStatus(StopStatus s) {
        return tag(s.label(), switch (s) {
            case COMPLETED -> "green";
            case FAILED -> "red";
            case ARRIVED -> "blue";
            case SKIPPED -> "ink";
            case PENDING -> "ochre";
        });
    }

    public static Label plate(String registration) {
        Label l = label(registration, "plate");
        l.setMinWidth(Region.USE_PREF_SIZE);
        return l;
    }

    public static Label gridRef(String ref) {
        Label l = label(ref, "grid-ref");
        l.setMinWidth(Region.USE_PREF_SIZE);
        return l;
    }

    public static Region progress(int percent) {
        StackPane track = new StackPane();
        track.getStyleClass().add("progress-track");
        track.setAlignment(Pos.CENTER_LEFT);
        Region fill = new Region();
        fill.getStyleClass().add("progress-fill");
        fill.maxWidthProperty().bind(track.widthProperty().multiply(Math.max(0, Math.min(100, percent)) / 100.0));
        track.getChildren().add(fill);
        track.setMinWidth(60);
        return track;
    }

    /** The little triangle of the web edition's "spot" figures. */
    public static Node spot() {
        SVGPath p = new SVGPath();
        p.setContent("M5 0.8 9.4 9.2H0.6z");
        p.setFill(Theme.INK);
        return p;
    }

    // ---------------------------------------------------------------- panels

    public static VBox panel(String title, Node headRight, Node body) {
        VBox panel = new VBox();
        panel.getStyleClass().add("panel");
        if (title != null) {
            HBox head = new HBox(12, label(title, "panel-head-title"), grow());
            head.getStyleClass().add("panel-head");
            if (headRight != null) {
                head.getChildren().add(headRight);
            }
            panel.getChildren().add(head);
        }
        if (body != null) {
            panel.getChildren().add(body);
            VBox.setVgrow(body, Priority.ALWAYS);
        }
        return panel;
    }

    public static VBox body(Node... nodes) {
        VBox b = new VBox(10, nodes);
        b.getStyleClass().add("panel-body");
        return b;
    }

    /** The page header: optional back link, title, a line under it, and actions on the right. */
    public static Node pageHead(String back, Runnable onBack, String title, String sub, Node... actions) {
        VBox left = new VBox(4);
        if (back != null) {
            Label b = label("← " + back, "back-link");
            b.setOnMouseClicked(e -> onBack.run());
            left.getChildren().add(b);
        }
        Label t = label(title, "page-title");
        t.setWrapText(true);
        left.getChildren().add(t);
        if (sub != null) {
            left.getChildren().add(wrap(sub, "page-sub"));
        }
        HBox acts = new HBox(8, actions);
        acts.setAlignment(Pos.BOTTOM_RIGHT);
        HBox head = new HBox(16, left, grow(), acts);
        head.setAlignment(Pos.BOTTOM_LEFT);
        return head;
    }

    public static ScrollPane page(Node... content) {
        VBox v = new VBox(16, content);
        v.getStyleClass().add("page");
        v.setMaxWidth(1680);
        StackPane center = new StackPane(v);
        center.setAlignment(Pos.TOP_CENTER);
        ScrollPane sp = new ScrollPane(center);
        sp.setFitToWidth(true);
        sp.getStyleClass().add("page-scroll");
        sp.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        return sp;
    }

    /** A KPI strip: figure, label and note in equal cells. */
    public static GridPane legendStrip(List<Node> cells) {
        GridPane g = new GridPane();
        g.getStyleClass().add("legend-strip");
        for (int i = 0; i < cells.size(); i++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(100.0 / cells.size());
            g.getColumnConstraints().add(cc);
            Node c = cells.get(i);
            if (i == cells.size() - 1) {
                c.getStyleClass().add("last");
            }
            g.add(c, i, 0);
            GridPane.setFillHeight(c, true);
        }
        return g;
    }

    public static VBox legendCell(Node figure, String label, Node note) {
        VBox cell = new VBox(2, figure, label(label, "legend-label"));
        if (note != null) {
            cell.getChildren().add(note);
        }
        cell.getStyleClass().add("legend-cell");
        cell.setMaxHeight(Double.MAX_VALUE);
        return cell;
    }

    public static Label legendFigure(String text) {
        return label(text, "legend-figure", "figure");
    }

    public static Label legendNote(String text) {
        return label(text, "legend-note");
    }

    /** A key/value grid like the web edition's {@code dl.facts}. */
    public static GridPane facts(Object... pairs) {
        GridPane g = new GridPane();
        g.setHgap(16);
        g.setVgap(6);
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            Label k = label(String.valueOf(pairs[i]), "fact-key");
            k.setMinWidth(Region.USE_PREF_SIZE);
            Node v = pairs[i + 1] instanceof Node n ? n : wrap(pairs[i + 1] == null ? "—" : String.valueOf(pairs[i + 1]), "fact-value");
            g.addRow(i / 2, k, v);
            GridPane.setHgrow(v, Priority.ALWAYS);
        }
        return g;
    }

    public static VBox empty(String title, String text) {
        VBox v = new VBox(4);
        v.getStyleClass().add("empty");
        v.setAlignment(Pos.CENTER);
        if (title != null) {
            v.getChildren().add(label(title, "empty-title"));
        }
        if (text != null) {
            Label t = wrap(text, "muted");
            t.setMaxWidth(420);
            t.setAlignment(Pos.CENTER);
            v.getChildren().add(t);
        }
        return v;
    }

    public static HBox flash(String text, boolean ok) {
        HBox h = new HBox(8, Icons.of(ok ? "circle-check" : "circle-x", 16, ok ? Theme.FOREST : Theme.ROAD), wrap(text));
        h.getStyleClass().addAll("flash", ok ? "flash-ok" : "flash-error");
        return h;
    }

    public static VBox field(String label, Node control, String hint) {
        VBox f = new VBox(4, label(label, "field-label"), control);
        if (hint != null) {
            f.getChildren().add(wrap(hint, "field-hint"));
        }
        if (control instanceof Region r) {
            r.setMaxWidth(Double.MAX_VALUE);
        }
        return f;
    }

    // ---------------------------------------------------------------- tables

    public static <T> TableView<T> table(Consumer<T> onOpen) {
        TableView<T> t = new TableView<>();
        t.getStyleClass().add("data-table");
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPlaceholder(muted("Nothing to show"));
        if (onOpen != null) {
            t.getStyleClass().add("clickable");
            t.setRowFactory(tv -> {
                TableRow<T> row = new TableRow<>();
                row.setOnMouseClicked(e -> {
                    if (!row.isEmpty() && e.getClickCount() >= 1) {
                        onOpen.accept(row.getItem());
                    }
                });
                return row;
            });
        }
        return t;
    }

    /** A text column. */
    public static <T> TableColumn<T, String> col(String title, double width, Function<T, String> value) {
        TableColumn<T, String> c = new TableColumn<>(title.toUpperCase());
        c.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(value.apply(cd.getValue())));
        c.setPrefWidth(width);
        c.setSortable(false);
        return c;
    }

    public static <T> TableColumn<T, String> colR(String title, double width, Function<T, String> value) {
        TableColumn<T, String> c = col(title, width, value);
        c.getStyleClass().add("r");
        c.setCellFactory(tc -> {
            TableCell<T, String> cell = new TableCell<>() {
                @Override
                protected void updateItem(String item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(empty ? null : item);
                }
            };
            cell.getStyleClass().add("r");
            return cell;
        });
        return c;
    }

    /** A column whose cells are nodes (tags, lights, two-line cells). */
    public static <T> TableColumn<T, T> nodeCol(String title, double width, Function<T, Node> render) {
        TableColumn<T, T> c = new TableColumn<>(title.toUpperCase());
        c.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue()));
        c.setCellFactory(tc -> new TableCell<>() {
            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                setText(null);
                setGraphic(empty || item == null ? null : render.apply(item));
                setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
            }
        });
        c.setPrefWidth(width);
        c.setSortable(false);
        return c;
    }

    /** "Main line / sub line" cell. */
    public static VBox two(String main, String sub, String... mainStyles) {
        VBox v = new VBox(1, label(main, mainStyles), label(sub, "cell-sub"));
        v.setAlignment(Pos.CENTER_LEFT);
        return v;
    }

    public static VBox two(Node main, String sub) {
        VBox v = new VBox(1, main, label(sub, "cell-sub"));
        v.setAlignment(Pos.CENTER_LEFT);
        return v;
    }

    /** Sets the table height to fit its rows (up to a maximum), like a table on a web page. */
    public static <T> void fitRows(TableView<T> t, int maxRows) {
        int rows = Math.max(1, Math.min(maxRows, t.getItems().size()));
        double h = 34 + rows * 41 + 2;
        t.setMinHeight(h);
        t.setPrefHeight(h);
        t.setMaxHeight(h);
    }

    public static Pane spacer(double w) {
        Pane p = new Pane();
        p.setMinWidth(w);
        p.setPrefWidth(w);
        return p;
    }

    public static Insets pad(double v) {
        return new Insets(v);
    }
}

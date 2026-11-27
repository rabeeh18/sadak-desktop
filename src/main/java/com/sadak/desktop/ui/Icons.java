package com.sadak.desktop.ui;

import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.paint.Paint;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The web edition's icon sprite (Lucide icons), turned into JavaFX shapes. Each symbol's circles, lines,
 * rects and polylines are converted to one SVG path so it can be stroked like the original.
 */
public final class Icons {

    private static final Map<String, String> PATHS = new HashMap<>();

    private Icons() {
    }

    static {
        try (InputStream in = Icons.class.getResourceAsStream("/com/sadak/desktop/icons.svg")) {
            Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in);
            NodeList symbols = doc.getElementsByTagName("symbol");
            for (int i = 0; i < symbols.getLength(); i++) {
                Element s = (Element) symbols.item(i);
                StringBuilder d = new StringBuilder();
                NodeList kids = s.getChildNodes();
                for (int k = 0; k < kids.getLength(); k++) {
                    if (kids.item(k) instanceof Element e) {
                        d.append(toPath(e)).append(' ');
                    }
                }
                PATHS.put(s.getAttribute("id").replaceFirst("^i-", ""), d.toString().trim());
            }
        } catch (Exception e) {
            throw new IllegalStateException("Could not read icons.svg", e);
        }
    }

    private static double n(Element e, String attr) {
        String v = e.getAttribute(attr);
        return v.isEmpty() ? 0 : Double.parseDouble(v);
    }

    private static String toPath(Element e) {
        return switch (e.getTagName()) {
            case "path" -> e.getAttribute("d");
            case "circle" -> {
                double cx = n(e, "cx"), cy = n(e, "cy"), r = n(e, "r");
                yield String.format(Locale.ROOT, "M%.3f %.3f a%.3f %.3f 0 1 0 %.3f 0 a%.3f %.3f 0 1 0 %.3f 0",
                    cx - r, cy, r, r, 2 * r, r, r, -2 * r);
            }
            case "line" -> String.format(Locale.ROOT, "M%.3f %.3f L%.3f %.3f", n(e, "x1"), n(e, "y1"), n(e, "x2"), n(e, "y2"));
            case "rect" -> {
                double x = n(e, "x"), y = n(e, "y"), w = n(e, "width"), h = n(e, "height"), r = n(e, "rx");
                if (r <= 0) {
                    yield String.format(Locale.ROOT, "M%.3f %.3f h%.3f v%.3f h%.3f Z", x, y, w, h, -w);
                }
                yield String.format(Locale.ROOT,
                    "M%.3f %.3f h%.3f a%.3f %.3f 0 0 1 %.3f %.3f v%.3f a%.3f %.3f 0 0 1 %.3f %.3f h%.3f a%.3f %.3f 0 0 1 %.3f %.3f v%.3f a%.3f %.3f 0 0 1 %.3f %.3f Z",
                    x + r, y, w - 2 * r, r, r, r, r, h - 2 * r, r, r, -r, r, -(w - 2 * r), r, r, -r, -r, -(h - 2 * r), r, r, r, -r);
            }
            case "polyline", "polygon" -> {
                String[] pts = e.getAttribute("points").trim().split("[\\s,]+");
                StringBuilder d = new StringBuilder();
                for (int i = 0; i + 1 < pts.length; i += 2) {
                    d.append(i == 0 ? "M" : " L").append(pts[i]).append(' ').append(pts[i + 1]);
                }
                if (e.getTagName().equals("polygon")) {
                    d.append(" Z");
                }
                yield d.toString();
            }
            default -> "";
        };
    }

    /** A stroked icon, {@code size} pixels square. */
    public static Node of(String name, double size, Paint color) {
        String d = PATHS.get(name);
        SVGPath p = new SVGPath();
        p.setContent(d == null ? "" : d);
        p.setFill(Color.TRANSPARENT);
        p.setStroke(color);
        p.setStrokeWidth(2);
        p.setStrokeLineCap(StrokeLineCap.ROUND);
        p.setStrokeLineJoin(StrokeLineJoin.ROUND);
        Group g = new Group(p);
        double scale = size / 24.0;
        g.setScaleX(scale);
        g.setScaleY(scale);
        StackPane box = new StackPane(new Group(g));
        box.setMinSize(size, size);
        box.setPrefSize(size, size);
        box.setMaxSize(size, size);
        box.getStyleClass().add("icon");
        box.setMouseTransparent(true);
        return box;
    }

    public static Node of(String name) {
        return of(name, 16, Theme.INK_2);
    }

    public static Node of(String name, Paint color) {
        return of(name, 16, color);
    }
}

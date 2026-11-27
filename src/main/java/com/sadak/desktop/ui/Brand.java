package com.sadak.desktop.ui;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;

/** The ਸੜਕ mark (sadak, "road", in Gurmukhi) with its middle letter in road red, and the SADAK title. */
public final class Brand {

    private Brand() {
    }

    public static Node gurmukhi(double size) {
        Text sa = new Text("ਸ");
        Text ra = new Text("ੜ");
        Text ka = new Text("ਕ");
        Font f = Font.font(Fonts.mark, FontWeight.EXTRA_BOLD, size);
        for (Text t : new Text[] {sa, ra, ka}) {
            t.setFont(f);
            t.setFill(Theme.INK);
        }
        ra.setFill(Theme.ROAD);
        TextFlow flow = new TextFlow(sa, ra, ka);
        flow.setLineSpacing(0);
        flow.setTranslateY(size * 0.09);
        flow.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        return flow;
    }

    public static Node mark(double size, String title, String sub) {
        Text t = new Text(title.toUpperCase());
        t.setFont(Font.font(Fonts.wide, FontWeight.BOLD, 15));
        t.setFill(Theme.INK);
        t.setStyle("-fx-letter-spacing: 2;");
        TextFlow titleFlow = new TextFlow(spaced(title.toUpperCase(), 15));
        VBox words = new VBox(0, titleFlow);
        if (sub != null) {
            words.getChildren().add(Ui.label(sub, "brand-sub"));
        }
        words.setAlignment(Pos.CENTER_LEFT);
        HBox box = new HBox(12, gurmukhi(size), words);
        box.setAlignment(Pos.CENTER_LEFT);
        return box;
    }

    /** JavaFX has no letter-spacing, so the wide title is set letter by letter with thin gaps. */
    public static Text[] spaced(String text, double size) {
        Text[] out = new Text[text.length()];
        Font f = Font.font(Fonts.wide, FontWeight.BOLD, size);
        for (int i = 0; i < text.length(); i++) {
            Text t = new Text(text.charAt(i) + (i < text.length() - 1 ? " " : ""));
            t.setFont(f);
            t.setFill(Theme.INK);
            out[i] = t;
        }
        return out;
    }
}

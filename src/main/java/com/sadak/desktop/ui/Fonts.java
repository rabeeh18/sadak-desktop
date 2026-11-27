package com.sadak.desktop.ui;

import javafx.scene.text.Font;

import java.io.IOException;
import java.io.InputStream;
import java.util.logging.Logger;

/**
 * The web edition's typefaces, bundled with the app so it looks the same offline: Archivo for text,
 * its expanded cut for the SADAK title, its condensed cut for figures, and Anek Gurmukhi for the ਸੜਕ mark.
 * Both families are under the SIL Open Font License (see fonts/OFL.txt). Without them, Segoe UI and
 * Nirmala UI stand in.
 */
public final class Fonts {

    private static final Logger log = Logger.getLogger(Fonts.class.getName());

    /** Family names as JavaFX knows them once loaded. */
    public static String text = "Segoe UI";
    public static String wide = "Segoe UI";
    public static String narrow = "Segoe UI";
    public static String mark = "Nirmala UI";

    private Fonts() {
    }

    public static void load() {
        for (String name : new String[] {"archivo-400", "archivo-500", "archivo-600", "archivo-700", "archivo-800",
                "archivo-wide-700", "archivo-narrow-800", "anek-800"}) {
            try (InputStream in = Fonts.class.getResourceAsStream("/com/sadak/desktop/fonts/" + name + ".ttf")) {
                if (in == null) {
                    continue;
                }
                Font f = Font.loadFont(in, 12);
                if (f == null) {
                    continue;
                }
                switch (name) {
                    case "archivo-400" -> text = f.getFamily();
                    case "archivo-wide-700" -> wide = f.getFamily();
                    case "archivo-narrow-800" -> narrow = f.getFamily();
                    case "anek-800" -> mark = f.getFamily();
                    default -> {
                    }
                }
            } catch (IOException e) {
                log.warning("Font " + name + " not loaded: " + e.getMessage());
            }
        }
        log.info("Fonts: text " + text + ", titles " + wide + ", figures " + narrow + ", mark " + mark);
    }

    /** Stylesheet rules that point the CSS font roles at the loaded families. */
    public static String css() {
        return ".root { -fx-font-family: '" + text + "'; }\n"
            + ".sheet-title { -fx-font-family: '" + wide + "'; }\n"
            + ".figure, .legend-figure, .detail-figure, .trk-eta, .phone-big, .desk-phone-no, .trk-phone { -fx-font-family: '" + narrow + "'; }\n";
    }
}

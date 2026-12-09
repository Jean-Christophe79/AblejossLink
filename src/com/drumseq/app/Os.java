package com.drumseq.app;

import java.io.File;

/** Ce qui change entre Mac, Windows et Linux : mots affichés, outils, ouverture d'un dossier. */
final class Os {
    private Os() { }

    private static final String N = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
    static final boolean MAC = N.contains("mac");
    static final boolean WIN = N.contains("win");

    /** « ce Mac », « ce PC », « cet ordinateur ». */
    static final String THIS = MAC ? "ce Mac" : WIN ? "ce PC" : "cet ordinateur";
    /** « le Mac », « le PC », « l'ordinateur ». */
    static final String THE = MAC ? "le Mac" : WIN ? "le PC" : "l'ordinateur";
    /** « Ouvrir dans le Finder », etc. */
    static final String OPEN = MAC ? "Ouvrir dans le Finder" : WIN ? "Ouvrir dans l'Explorateur" : "Ouvrir le dossier";

    /** Comment installer adb ici. */
    static String adbHelp() {
        if (MAC) return "Installe Android Studio, ou dans le Terminal : brew install android-platform-tools";
        if (WIN) return "Installe Android Studio, ou dans PowerShell : winget install Google.PlatformTools\n"
                + "(puis relance AblejossLink).";
        return "Installe Android Studio, ou dans un terminal : sudo apt install adb (Debian, Ubuntu…), "
                + "sudo dnf install android-tools (Fedora)…";
    }

    /** Ouvre un dossier dans le gestionnaire de fichiers. */
    static void open(File dir) {
        try {
            java.awt.Desktop.getDesktop().open(dir);
            return;
        } catch (Exception ignored) {
        }
        try {
            new ProcessBuilder(WIN ? "explorer" : MAC ? "open" : "xdg-open", dir.getAbsolutePath()).start();
        } catch (Exception ignored) {
        }
    }

    /** Un programme trouvé dans le PATH (null sinon). */
    static String which(String name) {
        String path = System.getenv("PATH");
        if (path == null) return null;
        for (String d : path.split(File.pathSeparator)) {
            for (String n : WIN ? new String[]{name + ".exe", name} : new String[]{name}) {
                File f = new File(d, n);
                if (f.isFile() && f.canExecute()) return f.getAbsolutePath();
            }
        }
        return null;
    }
}

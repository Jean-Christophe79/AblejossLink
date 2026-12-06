package com.drumseq.app;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Envoi du dossier préparé vers le téléphone / la tablette, par câble USB (outil adb d'Android).
 * Il faut le « débogage USB » activé sur l'appareil. On ne fait qu'ajouter ou remplacer
 * les fichiers de même nom : rien d'autre n'est effacé sur l'appareil.
 */
final class PrepSend {
    /** Dossier JossLink proposé par défaut sur l'appareil. */
    static final String DEFAULT_ROOT = "/sdcard/Documents/JossLink";

    static final class Device {
        String serial, state, label;

        @Override public String toString() { return label; }
    }

    private PrepSend() { }

    /** L'outil adb : Android Studio, Homebrew, ou le PATH. null s'il est introuvable. */
    static String findAdb() {
        String home = System.getProperty("user.home");
        String[] cands = {
                home + "/Library/Android/sdk/platform-tools/adb",
                "/opt/homebrew/bin/adb",
                "/usr/local/bin/adb",
        };
        for (String c : cands) if (new File(c).canExecute()) return c;
        String path = System.getenv("PATH");
        if (path != null) {
            for (String d : path.split(":")) {
                File f = new File(d, "adb");
                if (f.canExecute()) return f.getAbsolutePath();
            }
        }
        return null;
    }

    /** Appareils branchés (y compris ceux qui n'ont pas encore autorisé ce Mac : state = unauthorized). */
    static List<Device> devices(String adb) throws Exception {
        List<Device> out = new ArrayList<>();
        for (String line : run(adb, 20, "devices", "-l").split("\n")) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("List of") || line.startsWith("*")) continue;
            String[] p = line.split("\\s+");
            if (p.length < 2) continue;
            Device d = new Device();
            d.serial = p[0];
            d.state = p[1];
            String model = null;
            for (String s : p) if (s.startsWith("model:")) model = s.substring(6).replace('_', ' ');
            d.label = (model != null ? model : d.serial) + (d.state.equals("device") ? "" : " (" + d.state + ")");
            out.add(d);
        }
        return out;
    }

    /**
     * Dossier JossLink de l'appareil : Documents/JossLink s'il existe, sinon un dossier qui contient
     * déjà Morceaux et Setlists (dossier choisi ailleurs dans JossLink). null si aucun n'est trouvé.
     */
    static String findRoot(String adb, String serial) throws Exception {
        if (isJossLinkDir(adb, serial, DEFAULT_ROOT)) return DEFAULT_ROOT;
        String found = shell(adb, serial, 60, "find /sdcard -maxdepth 4 -type d -name Setlists 2>/dev/null");
        for (String line : found.split("\n")) {
            line = line.trim();
            if (!line.endsWith("/Setlists")) continue;
            String parent = line.substring(0, line.length() - "/Setlists".length());
            if (parent.contains("/Android/")) continue;
            if (isJossLinkDir(adb, serial, parent)) return parent;
        }
        return null;
    }

    private static boolean isJossLinkDir(String adb, String serial, String dir) throws Exception {
        String r = shell(adb, serial, 20, "[ -d " + q(dir + "/Morceaux") + " ] && echo yes");
        return r.trim().equals("yes");
    }

    /**
     * Copie out/Morceaux/*, out/Sons/*, out/Setlists/* dans root sur l'appareil, fichier par fichier.
     * Renvoie le nombre de fichiers envoyés.
     */
    static int send(String adb, String serial, String root, File out, Consumer<String> progress) throws Exception {
        List<String[]> jobs = new ArrayList<>(); // {fichier local, dossier distant}
        File morceaux = new File(out, "Morceaux");
        File[] folders = morceaux.listFiles(File::isDirectory);
        if (folders != null) {
            Arrays.sort(folders);
            for (File d : folders) add(jobs, d, root + "/Morceaux/" + d.getName(), ".json");
        }
        add(jobs, new File(out, "Sons"), root + "/Sons", null);
        add(jobs, new File(out, "Setlists"), root + "/Setlists", ".json");
        if (jobs.isEmpty()) throw new Exception("le dossier « " + out.getName() + " » est vide.");
        List<String> dirs = new ArrayList<>();
        for (String[] j : jobs) if (!dirs.contains(j[1])) dirs.add(j[1]);
        StringBuilder mk = new StringBuilder("mkdir -p");
        for (String d : dirs) mk.append(' ').append(q(d));
        shell(adb, serial, 30, mk.toString());
        int n = 0;
        for (String[] j : jobs) {
            n++;
            File f = new File(j[0]);
            progress.accept(n + "/" + jobs.size() + " · " + f.getName());
            run(adb, 600, "-s", serial, "push", f.getAbsolutePath(), j[1] + "/" + f.getName());
        }
        return n;
    }

    private static void add(List<String[]> jobs, File dir, String remote, String ext) {
        File[] fs = dir.listFiles(f -> f.isFile() && !f.getName().startsWith(".")
                && (ext == null || f.getName().toLowerCase().endsWith(ext)));
        if (fs == null) return;
        Arrays.sort(fs);
        for (File f : fs) jobs.add(new String[]{f.getAbsolutePath(), remote});
    }

    /** Chemin entre apostrophes pour le shell de l'appareil. */
    private static String q(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    private static String shell(String adb, String serial, int timeoutSec, String cmd) throws Exception {
        return run(adb, timeoutSec, "-s", serial, "shell", cmd);
    }

    private static String run(String adb, int timeoutSec, String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add(adb);
        cmd.addAll(Arrays.asList(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream in = p.getInputStream()) {
                byte[] b = new byte[8192];
                int k;
                while ((k = in.read(b)) > 0) bo.write(b, 0, k);
            } catch (Exception ignored) { }
        });
        reader.start();
        if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new Exception("l'appareil ne répond pas (câble débranché ?)");
        }
        reader.join(2000);
        String o = new String(bo.toByteArray(), StandardCharsets.UTF_8);
        if (p.exitValue() != 0 && args.length > 0 && !args[0].equals("devices")) {
            String msg = o.trim();
            boolean shellCmd = Arrays.asList(args).contains("shell");
            if (!shellCmd || msg.contains("error:")) throw new Exception(msg.isEmpty() ? "échec de adb" : msg);
        }
        return o;
    }
}

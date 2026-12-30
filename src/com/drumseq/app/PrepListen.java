package com.drumseq.app;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;

/**
 * Deux fichiers sont-ils le même enregistrement ? Un sample réglé autrement dans Ableton (volume, début ou fin un peu
 * déplacés) donne un autre fichier, mais c'est le même son : on compare les ondes, pas les octets.
 */
final class PrepListen {
    private PrepListen() { }

    /** Début comparé pour trouver le décalage, puis durée vérifiée (secondes). */
    private static final double HEAD = 0.3, CHECK = 3;
    private static final double SAME = 0.99, ENERGY = 0.8;

    static final class Wave {
        int rate;
        float[] x = {};
        double energy;
        double[] re, im;   // spectre du début
    }

    /** Le son en mono (ses premières secondes) ; null : illisible. */
    static Wave read(File f) {
        File wav = null;
        try {
            wav = File.createTempFile("josslink-ecoute", ".wav");
            PrepExport.toPcm(f, wav);
            Wave w = new Wave();
            try (RandomAccessFile in = new RandomAccessFile(wav, "r")) {
                byte[] h = new byte[8];
                in.seek(12);
                int ch = 0;
                while (true) {
                    in.readFully(h);
                    int n = ByteBuffer.wrap(h, 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
                    if (h[0] == 'f' && h[1] == 'm') {
                        byte[] b = new byte[n];
                        in.readFully(b);
                        ByteBuffer q = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
                        ch = q.getShort(2);
                        w.rate = q.getInt(4);
                        if (q.getShort(14) != 16) return null;
                        if ((n & 1) == 1) in.skipBytes(1);
                    } else if (h[0] == 'd' && h[1] == 'a') {
                        if (ch < 1) return null;
                        long left = Math.min(n < 0 ? Long.MAX_VALUE : n, in.length() - in.getFilePointer());
                        byte[] b = new byte[(int) Math.min(left, (long) (CHECK * w.rate) * 2 * ch)];
                        in.readFully(b);
                        ByteBuffer q = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
                        w.x = new float[b.length / (2 * ch)];
                        for (int i = 0; i < w.x.length; i++) {
                            int s = 0;
                            for (int c = 0; c < ch; c++) s += q.getShort();
                            w.x[i] = s / (32768f * ch);
                            w.energy += w.x[i] * w.x[i];
                        }
                        break;
                    } else in.seek(in.getFilePointer() + n + (n & 1));
                }
            }
            return w.energy > 0 ? w : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (wav != null) wav.delete();
        }
    }

    /** Écart de volume de a par rapport à b (dB) si c'est le même enregistrement ; NaN sinon. */
    static double sameGain(Wave a, Wave b) {
        if (a == null || b == null || a.rate != b.rate) return Double.NaN;
        spectrum(a);
        spectrum(b);
        int n = a.re.length;
        double[] re = new double[n], im = new double[n];
        for (int i = 0; i < n; i++) {   // A × conj(B), puis transformée inverse (parties échangées)
            re[i] = a.im[i] * b.re[i] - a.re[i] * b.im[i];
            im[i] = a.re[i] * b.re[i] + a.im[i] * b.im[i];
        }
        fft(re, im);
        int at = 0;
        for (int i = 1; i < n; i++) if (im[i] > im[at]) at = i;
        int lag = at > n / 2 ? at - n : at;   // a[i + lag] = b[i]
        double ab = 0, aa = 0, bb = 0;
        for (int i = Math.max(0, -lag); i < b.x.length && i + lag < a.x.length; i++) {
            double p = a.x[i + lag], q = b.x[i];
            ab += p * q;
            aa += p * p;
            bb += q * q;
        }
        if (aa < ENERGY * a.energy || bb < ENERGY * b.energy || ab < SAME * Math.sqrt(aa * bb)) return Double.NaN;
        return 10 * Math.log10(aa / bb);
    }

    private static void spectrum(Wave w) {
        if (w.re != null) return;
        int head = (int) (HEAD * w.rate), n = Integer.highestOneBit(2 * head) << 1;
        w.re = new double[n];
        w.im = new double[n];
        for (int i = 0; i < Math.min(head, w.x.length); i++) w.re[i] = w.x[i];
        fft(w.re, w.im);
    }

    private static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int b = n >> 1;
            for (; (j & b) != 0; b >>= 1) j ^= b;
            j ^= b;
            if (i < j) {
                double t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        double[] c = new double[n / 2], s = new double[n / 2];
        for (int i = 0; i < n / 2; i++) { c[i] = Math.cos(2 * Math.PI * i / n); s[i] = -Math.sin(2 * Math.PI * i / n); }
        for (int len = 2; len <= n; len <<= 1) {
            int half = len / 2, step = n / len;
            for (int i = 0; i < n; i += len) for (int k = 0; k < half; k++) {
                double wr = c[k * step], wi = s[k * step], xr = re[i + k + half], xi = im[i + k + half];
                double tr = xr * wr - xi * wi, ti = xr * wi + xi * wr;
                re[i + k + half] = re[i + k] - tr;
                im[i + k + half] = im[i + k] - ti;
                re[i + k] += tr;
                im[i + k] += ti;
            }
        }
    }
}

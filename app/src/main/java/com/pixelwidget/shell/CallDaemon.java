package com.pixelwidget.shell;

import android.media.AudioRecord;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Proces pomocniczy nagrywania rozmów. Aplikacja uruchamia go raz przez debugowanie bezprzewodowe:
 * {@code CLASSPATH=<apk> app_process / com.pixelwidget.shell.CallDaemon <token> <wersja>}.
 * Działa jako użytkownik „shell”, więc ma dostęp do źródeł dźwięku rozmowy (VOICE_CALL / UPLINK / DOWNLINK)
 * i do przechwytywania dźwięku komunikatorów. Niczego nie zapisuje — przesyła surowy dźwięk do aplikacji przez
 * lokalne gniazdo; bez znajomości losowego tokenu nikt inny nie może z niego skorzystać.
 *
 * Protokół (linie tekstu, potem dane):
 *   token\nPING\n                         → "OK <wersja> <uid>\n"
 *   token\nPROBE <src>\n                   → "<src> <stan> <poziom>\n" (próba 0,6 s)
 *   token\nREC <srcL> <srcR|-> <rate>\n    → "OK\n" + strumień PCM 16-bit stereo (L/R), aż aplikacja zamknie gniazdo
 *   token\nEXIT\n                         → kończy proces
 */
public final class CallDaemon {
    /**
     * Port TCP na 127.0.0.1. (Gniazda uniksowe procesu „shell” są dla aplikacji zablokowane przez SELinux —
     * połączenie TCP z localhost jest dozwolone; dostęp chroni losowy token.)
     */
    public static final int PORT = 47253;

    private static String token;
    private static int version;

    private CallDaemon() {
    }

    /** Stan przygotowania środowiska (ActivityThread / kontekst) — robione w tle, żeby nie blokować gniazda. */
    private static volatile String initState = "pending";
    private static final Object initLock = new Object();

    static void log(String m) {
        System.out.println(SystemClock.uptimeMillis() + " " + m);
        System.out.flush();
    }

    public static void main(String[] args) {
        if (args.length < 1) {
            System.err.println("brak tokenu");
            return;
        }
        token = args[0];
        version = args.length > 1 ? parse(args[1]) : 0;
        log("start pid=" + android.os.Process.myPid() + " uid=" + android.os.Process.myUid() + " sdk=" + Build.VERSION.SDK_INT + " v=" + version);
        // Najpierw gniazdo: aplikacja od razu widzi, że proces żyje (nawet gdy przygotowanie dźwięku trwa / zawiedzie).
        ServerSocket server;
        try {
            server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT), 8);
        } catch (Throwable t) {
            // już działa inna kopia
            log("socket: " + t);
            return;
        }
        log("listen 127.0.0.1:" + PORT);
        final ServerSocket srv = server;
        Thread acceptor = new Thread(() -> {
            while (true) {
                try {
                    final Socket s = srv.accept();
                    new Thread(() -> handle(s), "client").start();
                } catch (Throwable t) {
                    SystemClock.sleep(200);
                }
            }
        }, "accept");
        acceptor.setDaemon(true);
        acceptor.start();
        try {
            Looper.prepareMainLooper();
        } catch (Throwable t) {
            log("looper: " + t);
        }
        // ActivityThread (i jego Handler) musi powstać w wątku z pętlą — w głównym, ale dopiero po otwarciu gniazda,
        // żeby ewentualne zawieszenie nie blokowało połączenia z aplikacją.
        new android.os.Handler(Looper.getMainLooper()).post(CallDaemon::doInit);
        try {
            Looper.loop();
        } catch (Throwable t) {
            log("loop: " + t);
        }
        // pętla nie powinna się skończyć; gdyby jednak — trzymaj proces przy życiu dla gniazda
        while (true) SystemClock.sleep(60_000);
    }

    private static void doInit() {
        try {
            ShellEnv.init();
            initState = "ok";
            log("init ok");
        } catch (Throwable t) {
            Throwable c = t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null ? t.getCause() : t;
            initState = ("err:" + c.getClass().getSimpleName() + ":" + c.getMessage()).replace(' ', '_').replace('\n', '_');
            log("init: " + t);
            t.printStackTrace(System.out);
        }
        synchronized (initLock) {
            initLock.notifyAll();
        }
    }

    /** Czeka (najwyżej kilka sekund) na przygotowanie środowiska przed otwarciem źródła dźwięku. */
    private static void awaitInit() {
        long end = SystemClock.uptimeMillis() + 8000;
        synchronized (initLock) {
            while (initState.equals("pending") && SystemClock.uptimeMillis() < end) {
                try {
                    initLock.wait(250);
                } catch (InterruptedException ignored) {
                }
            }
        }
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static String readLine(java.io.InputStream in) throws java.io.IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1 && c != '\n') {
            if (sb.length() > 200) break;
            sb.append((char) c);
        }
        return c == -1 && sb.length() == 0 ? null : sb.toString();
    }

    private static void handle(Socket s) {
        try {
            java.io.InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            String t = readLine(in);
            if (t == null || !t.equals(token)) {
                s.close();
                return;
            }
            String cmd = readLine(in);
            if (cmd == null) {
                s.close();
                return;
            }
            String[] p = cmd.trim().split(" ");
            switch (p[0]) {
                case "PING":
                    out.write(("OK " + version + " " + android.os.Process.myUid() + " " + Build.VERSION.SDK_INT + " " + initState + "\n").getBytes(StandardCharsets.UTF_8));
                    break;
                case "PROBE":
                    out.write((probe(p.length > 1 ? p[1] : "call") + "\n").getBytes(StandardCharsets.UTF_8));
                    break;
                case "REC":
                    record(s, in, out, p.length > 1 ? p[1] : "call", p.length > 2 ? p[2] : "-", p.length > 3 ? parse(p[3]) : 16000);
                    break;
                case "EXIT":
                    out.write("BYE\n".getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    System.exit(0);
                    break;
                default:
                    out.write("ERR\n".getBytes(StandardCharsets.UTF_8));
            }
            out.flush();
        } catch (Throwable ignored) {
        } finally {
            try {
                s.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /** Źródło dźwięku: mono (direct) albo stereo (odtwarzanie). */
    private static final class Src {
        final AudioRecord rec;
        final boolean stereo;
        final boolean playback;

        Src(AudioRecord rec, boolean stereo, boolean playback) {
            this.rec = rec;
            this.stereo = stereo;
            this.playback = playback;
        }

        void release() {
            try {
                rec.stop();
            } catch (Throwable ignored) {
            }
            try {
                rec.release();
            } catch (Throwable ignored) {
            }
            if (playback) ShellEnv.releasePlayback();
        }
    }

    private static Src open(String name, int rate) throws Exception {
        awaitInit();
        if (name.equals("play")) {
            if (Build.VERSION.SDK_INT < 33) throw new UnsupportedOperationException("Android 13+");
            return new Src(ShellEnv.playback(rate), true, true);
        }
        if (!initState.equals("ok")) throw new IllegalStateException("Przygotowanie_dźwięku:_" + initState);
        int source = ShellEnv.sourceOf(name);
        if (source < 0) throw new IllegalArgumentException(name);
        return new Src(ShellEnv.direct(source, rate), false, false);
    }

    /** Czy źródło da się otworzyć i jaki ma poziom (0..32767) w krótkiej próbce. */
    private static String probe(String name) {
        Src src = null;
        try {
            src = open(name, 16000);
            src.rec.startRecording();
            short[] buf = new short[src.stereo ? 640 : 320];
            long end = SystemClock.uptimeMillis() + 600;
            double sum = 0;
            long n = 0;
            int peak = 0;
            while (SystemClock.uptimeMillis() < end) {
                int r = src.rec.read(buf, 0, buf.length);
                if (r <= 0) break;
                for (int i = 0; i < r; i++) {
                    int v = Math.abs(buf[i]);
                    sum += (double) v * v;
                    if (v > peak) peak = v;
                }
                n += r;
            }
            int rms = n > 0 ? (int) Math.sqrt(sum / n) : 0;
            return name + " ok " + rms + " " + peak + " " + n;
        } catch (Throwable t) {
            return name + " err " + t.getClass().getSimpleName() + ":" + String.valueOf(t.getMessage()).replace(' ', '_').replace('\n', '_');
        } finally {
            if (src != null) src.release();
        }
    }

    /**
     * Strumień PCM 16-bit stereo: lewy kanał = [l], prawy = [r] (albo kopia lewego). Tempo nadaje lewe źródło,
     * prawe czytane bez czekania (brakujące próbki = cisza). Kończy się, gdy aplikacja zamknie gniazdo.
     */
    private static void record(Socket s, java.io.InputStream in, OutputStream out, String l, String r, int rate) throws Exception {
        Src a = null;
        Src b = null;
        try {
            a = open(l, rate);
            if (!r.equals("-")) {
                try {
                    b = open(r, rate);
                } catch (Throwable t) {
                    b = null;
                }
            }
            a.rec.startRecording();
            if (b != null) b.rec.startRecording();
            out.write(("OK " + (b != null ? "2" : "1") + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            int frames = rate / 50; // 20 ms
            short[] ba = new short[a.stereo ? frames * 2 : frames];
            short[] bb = new short[b != null && b.stereo ? frames * 2 : frames];
            byte[] outBuf = new byte[frames * 4];
            while (true) {
                int na = a.rec.read(ba, 0, ba.length);
                if (na < 0) throw new java.io.IOException("read " + na);
                int fa = a.stereo ? na / 2 : na;
                int fb = 0;
                if (b != null) {
                    int nb = b.rec.read(bb, 0, b.stereo ? fa * 2 : fa, AudioRecord.READ_NON_BLOCKING);
                    if (nb > 0) fb = b.stereo ? nb / 2 : nb;
                }
                for (int i = 0; i < fa; i++) {
                    int va = a.stereo ? (ba[i * 2] + ba[i * 2 + 1]) / 2 : ba[i];
                    int vb;
                    if (b == null) vb = va;
                    else if (i < fb) vb = b.stereo ? (bb[i * 2] + bb[i * 2 + 1]) / 2 : bb[i];
                    else vb = 0;
                    outBuf[i * 4] = (byte) va;
                    outBuf[i * 4 + 1] = (byte) (va >> 8);
                    outBuf[i * 4 + 2] = (byte) vb;
                    outBuf[i * 4 + 3] = (byte) (vb >> 8);
                }
                out.write(outBuf, 0, fa * 4);
                // aplikacja zamknęła połączenie → koniec
                if (in.available() < 0) break;
            }
        } finally {
            if (a != null) a.release();
            if (b != null) b.release();
        }
    }
}

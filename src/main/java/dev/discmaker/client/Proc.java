package dev.discmaker.client;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Runs an external program, streaming its merged output line by line. */
final class Proc {

    record Result(int exit, String output) {
    }

    private static volatile Process current;

    private Proc() {
    }

    static Result run(List<String> cmd, Consumer<String> onLine, long timeoutSec) throws Exception {
        return run(cmd, onLine, timeoutSec, true);
    }

    /** Like run, but "Отмена" in the menu does not kill it (for the file dialog). */
    static Result runDetached(List<String> cmd, long timeoutSec) throws Exception {
        return run(cmd, null, timeoutSec, false);
    }

    private static Result run(List<String> cmd, Consumer<String> onLine, long timeoutSec, boolean track) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
        pb.environment().put("PYTHONIOENCODING", "utf-8");
        pb.environment().put("PYTHONUTF8", "1");
        pb.directory(DiscSettings.dir().toFile());
        java.nio.file.Files.createDirectories(DiscSettings.dir());
        Process p;
        try {
            p = pb.start();
        } catch (java.io.IOException e) {
            throw new java.io.IOException("не удалось запустить " + cmd.get(0) + ": " + e.getMessage(), e);
        }
        if (track) current = p;
        p.getOutputStream().close();
        ArrayDeque<String> tail = new ArrayDeque<>();
        StringBuilder all = new StringBuilder();
        Thread reader = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    synchronized (all) {
                        if (all.length() < 200_000) all.append(line).append('\n');
                        tail.addLast(line);
                        if (tail.size() > 40) tail.removeFirst();
                    }
                    if (onLine != null) onLine.accept(line);
                }
            } catch (Exception ignored) {
                // process killed
            }
        }, "DiscMaker-proc-reader");
        reader.setDaemon(true);
        reader.start();
        try {
            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                kill(p);
                throw new DiscError(DiscError.Code.DM_103, cmd.get(0) + " не ответил за " + timeoutSec + " с");
            }
            reader.join(2000);
            synchronized (all) {
                return new Result(p.exitValue(), all.toString());
            }
        } finally {
            if (track) current = null;
        }
    }

    /** Quick "does this program exist" probe; null when it cannot be started or fails. */
    static String probe(List<String> cmd) {
        try {
            Result r = run(cmd, null, 30);
            return r.exit() == 0 ? r.output().trim() : null;
        } catch (Exception e) {
            return null;
        }
    }

    static void killCurrent() {
        Process p = current;
        if (p != null) kill(p);
    }

    private static void kill(Process p) {
        p.descendants().forEach(ProcessHandle::destroyForcibly);
        p.destroyForcibly();
    }
}

package dev.discmaker.client;

import net.minecraft.client.Minecraft;

import java.util.List;
import java.util.function.Consumer;

/**
 * The OS "open file" dialog. Minecraft 26.x has no file dialog of its own (no tinyfd), so a small
 * system program shows it: PowerShell on Windows, osascript on macOS, zenity or kdialog on Linux.
 * Players can also drag a file onto the game window or paste its path into the link field.
 */
final class FilePicker {

    static final String EXTENSIONS = "mp3;wav;ogg;oga;flac;m4a;aac;opus;webm;mp4;mkv;mov;avi;wma;aiff";

    private static volatile boolean open;

    private FilePicker() {
    }

    static boolean isOpen() {
        return open;
    }

    /** Shows the dialog on a background thread; onPicked gets the path on the client thread. */
    static void pick(Consumer<String> onPicked, Consumer<DiscError> onError) {
        if (open) return;
        open = true;
        Thread t = new Thread(() -> {
            try {
                String path = runDialog();
                if (path != null && !path.isBlank()) Minecraft.getInstance().execute(() -> onPicked.accept(path.trim()));
            } catch (Exception e) {
                DiscMakerClient.LOG.warn("File dialog failed", e);
                DiscError err = new DiscError(DiscError.Code.DM_602, e.getMessage(), e);
                Minecraft.getInstance().execute(() -> onError.accept(err));
            } finally {
                open = false;
            }
        }, "DiscMaker-filepicker");
        t.setDaemon(true);
        t.start();
    }

    private static String runDialog() throws Exception {
        if (Tools.WINDOWS) {
            String filter = "*." + EXTENSIONS.replace(";", ";*.");
            String script = "[Console]::OutputEncoding=[Text.Encoding]::UTF8;"
                    + "Add-Type -AssemblyName System.Windows.Forms;"
                    + "$o=New-Object System.Windows.Forms.Form -Property @{TopMost=$true;ShowInTaskbar=$false};"
                    + "$d=New-Object System.Windows.Forms.OpenFileDialog;"
                    + "$d.Title='Custom Disc Maker';"
                    + "$d.Filter='Audio/video|" + filter + "|*.*|*.*';"
                    + "if($d.ShowDialog($o) -eq 'OK'){[Console]::Out.Write($d.FileName)}";
            return output(List.of("powershell", "-NoProfile", "-STA", "-ExecutionPolicy", "Bypass", "-Command", script));
        }
        if (Tools.MAC) {
            return output(List.of("osascript", "-e", "POSIX path of (choose file with prompt \"Custom Disc Maker\")"));
        }
        if (Proc.probe(List.of("zenity", "--version")) != null) {
            return output(List.of("zenity", "--file-selection", "--title=Custom Disc Maker"));
        }
        if (Proc.probe(List.of("kdialog", "--version")) != null) {
            return output(List.of("kdialog", "--getopenfilename", System.getProperty("user.home")));
        }
        throw new Exception("нет zenity или kdialog");
    }

    /** Cancel in the dialog gives a non-zero exit or empty output: both mean "nothing picked". */
    private static String output(List<String> cmd) throws Exception {
        Proc.Result r = Proc.runDetached(cmd, 30 * 60);
        if (r.exit() != 0) return null;
        String[] lines = r.output().trim().split("\\R");
        return lines.length == 0 ? null : lines[lines.length - 1].trim();
    }
}

package me.ailinux.workspace;

import java.io.*;
import java.security.MessageDigest;
import java.util.Locale;

final class NovaModel {
    static final String NAME = "vosk-model-small-de-0.15";
    interface Assets { InputStream open(String path) throws IOException; }

    static File prepare(File base, Assets assets) throws Exception {
        File dir = new File(base, NAME);
        if (!dir.exists() && base.getUsableSpace() < 110_000_000L)
            throw new IOException("space");
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                assets.open("nova.sha256"), java.nio.charset.StandardCharsets.UTF_8))) {
            int count = 0;
            for (String line; (line = reader.readLine()) != null;) {
                String[] pair = line.split(" ", 2);
                String path = pair[1];
                if (!path.startsWith(NAME + "/") || path.contains("..")) throw new IOException();
                File target = new File(base, path);
                count++;
                if (target.isFile() && pair[0].equals(copy(new FileInputStream(target), null))) continue;
                File parent = target.getParentFile();
                if (parent == null || (!parent.isDirectory() && !parent.mkdirs())) throw new IOException();
                File tmp = new File(parent, target.getName() + ".tmp");
                try (OutputStream out = new FileOutputStream(tmp)) {
                    if (!pair[0].equals(copy(assets.open(path), out))) throw new IOException();
                }
                if (!tmp.renameTo(target)) throw new IOException();
            }
            if (count != 15) throw new IOException();
        }
        return dir;
    }

    private static String copy(InputStream input, OutputStream out) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (InputStream in = input) {
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) != -1;) {
                sha.update(buf, 0, n);
                if (out != null) out.write(buf, 0, n);
            }
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : sha.digest()) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
        return hex.toString();
    }
}

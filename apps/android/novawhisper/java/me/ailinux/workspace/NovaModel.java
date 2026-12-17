package me.ailinux.workspace;

import java.io.*;
import java.security.MessageDigest;
import java.util.Locale;

/** Hash-verified copy of the bundled Whisper model into no-backup storage. */
final class NovaModel {
    static final String NAME = "ggml-small-q5_1.bin";
    static final String SHA256 =
            "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb";
    interface Assets { InputStream open(String path) throws IOException; }

    static File prepare(File base, Assets assets) throws Exception {
        File target = new File(base, NAME);
        if (target.isFile() && SHA256.equals(copy(new FileInputStream(target), null)))
            return target;
        if (base.getUsableSpace() < 230_000_000L) throw new IOException("space");
        File tmp = new File(base, NAME + ".tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            if (!SHA256.equals(copy(assets.open(NAME), out))) throw new IOException("hash");
        }
        if (!tmp.renameTo(target)) throw new IOException("rename");
        return target;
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

package me.ailinux.workspace;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** An opaque, revision-bound Android accessibility target, not a bare tree path. */
final class SceneTargetIdentity {
    private SceneTargetIdentity() {}

    static String checkedTarget(String target) {
        if (!target.isEmpty() && target.trim().isEmpty())
            throw new IllegalArgumentException("blank target_id is not a coordinate fallback");
        return target;
    }

    static boolean exactLabel(String wanted, CharSequence text, CharSequence description) {
        return !wanted.isEmpty() && ((text != null && wanted.equalsIgnoreCase(text.toString().trim()))
                || (description != null && wanted.equalsIgnoreCase(description.toString().trim())));
    }

    static String create(String path, long revision, String... fields) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String value : fields) {
                byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
                digest.update((Integer.toString(bytes.length) + ":").getBytes(StandardCharsets.US_ASCII));
                digest.update(bytes);
            }
            byte[] sum = digest.digest();
            StringBuilder id = new StringBuilder("a11y:").append(path).append(':').append(revision).append(':');
            for (int i = 0; i < 16; i++) {
                id.append(Character.forDigit((sum[i] >>> 4) & 15, 16));
                id.append(Character.forDigit(sum[i] & 15, 16));
            }
            return id.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static String pathForRevision(String id, long revision) {
        if (id == null || id.length() > 350)
            throw new IllegalArgumentException("target_id must come from the current vision scene");
        String[] parts = id.split(":", -1);
        if (parts.length != 4 || !"a11y".equals(parts[0])
                || !parts[1].matches("0(?:[.][0-9]{1,6}){0,18}")
                || !Long.toString(revision).equals(parts[2])
                || !parts[3].matches("[0-9a-f]{32}"))
            throw new IllegalArgumentException("stale or invalid target_id; observe the current scene again");
        return parts[1];
    }
}

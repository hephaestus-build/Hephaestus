package de.tum.cit.aet.hephaestus.practices.version;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * SHA-256 over a sequence of fields, each framed by its byte length so that no two different field
 * sequences can produce the same input — {@code ("ab", "c")} and {@code ("a", "bc")} hash apart.
 * Every catalog digest and fingerprint is built here so they all share that guarantee.
 */
@NamedInterface(name = "version", propagate = false)
public final class CanonicalDigest {

    private final MessageDigest digest = sha256();

    public CanonicalDigest add(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        digest.update(bytes);
        return this;
    }

    public CanonicalDigest addNullable(@Nullable String value) {
        if (value == null) {
            digest.update((byte) 0);
            return this;
        }
        digest.update((byte) 1);
        return add(value);
    }

    public CanonicalDigest addInt(int value) {
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(value).array());
        return this;
    }

    public String hex() {
        return HexFormat.of().formatHex(digest.digest());
    }

    public static String sha256Hex(String value) {
        return HexFormat.of().formatHex(sha256().digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}

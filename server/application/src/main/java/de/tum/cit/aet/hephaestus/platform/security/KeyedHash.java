package de.tum.cit.aet.hephaestus.platform.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * What the server keeps instead of an erased value that it must recognize again. The key is a stored system secret, so a
 * rotation of the system key keeps each hash. A hash starts with {@code ~}, which no slug and no provider key contains.
 */
public final class KeyedHash {
    private static final String ALGORITHM = "HmacSHA256";

    private KeyedHash() {}

    /** The hash of {@code message} under the secret stored as {@code keyName}. Creates the secret on first use. */
    public static String of(StoredSystemSecrets secrets, String keyName, String message) {
        byte[] key = secrets.find(keyName)
                .or(() -> {
                    secrets.ensure(keyName, 32);
                    return secrets.find(keyName);
                })
                .orElseThrow(() -> new IllegalStateException("The key was not stored: " + keyName));
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            byte[] digest = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
            return "~" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", e);
        }
    }
}

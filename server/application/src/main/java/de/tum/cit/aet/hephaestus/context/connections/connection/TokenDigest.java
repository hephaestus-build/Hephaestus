package de.tum.cit.aet.hephaestus.context.connections.connection;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Names a token without telling it, so the database can refuse the same token twice. A provider makes its tokens from
 * enough random characters that nobody can guess one from its digest.
 */
final class TokenDigest {
    private TokenDigest() {}

    /** The provider ignores spaces around a token, so they make no other token. */
    static String of(String token) {
        try {
            byte[] value = token.strip().getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Every Java runtime has SHA-256", impossible);
        }
    }
}

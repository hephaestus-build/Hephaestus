package de.tum.cit.aet.hephaestus.context.integrations.github.connections.client;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/** The key of this server's GitHub App. Its JWT is the credential with which the App itself calls GitHub. */
@Component
class GitHubAppKey {
    private final long appId;
    private final boolean configured;
    private final PrivateKey privateKey;

    GitHubAppKey(GitHubProperties properties) {
        var app = properties.app();
        this.appId = app.id();
        this.configured = appId > 0 && app.hasSigningKey();
        this.privateKey = configured ? loadKey(app.privateKeyLocation(), app.privateKey()) : generateEphemeralRsaKey();
    }

    boolean isConfigured() {
        return configured;
    }

    long appId() {
        return appId;
    }

    /**
     * A JWT for a few minutes, so ask for one before each request. It starts 60 seconds ago, because the clocks of two
     * servers differ, and ends after 9 minutes, because GitHub refuses one that lives longer than 10.
     *
     * @throws IllegalStateException if the App is not configured
     */
    String jwt() {
        if (!configured) throw new IllegalStateException("GitHub App credentials not configured.");
        Instant now = Instant.now();
        return JWT.create()
                .withIssuer(String.valueOf(appId))
                .withIssuedAt(Date.from(now.minusSeconds(60)))
                .withExpiresAt(Date.from(now.plusSeconds(9 * 60)))
                .sign(Algorithm.RSA256(null, (RSAPrivateKey) privateKey));
    }

    private static PrivateKey loadKey(@Nullable Resource privateKeyRes, @Nullable String privateKeyPem) {
        try {
            if (privateKeyPem != null && !privateKeyPem.isBlank()) {
                return parsePemPrivateKey(privateKeyPem);
            }
            if (privateKeyRes != null && privateKeyRes.exists()) {
                String pemKey = new String(privateKeyRes.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                return parsePemPrivateKey(pemKey);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read private key", e);
        }
        throw new IllegalStateException("No GitHub App private key configured.");
    }

    private static PrivateKey parsePemPrivateKey(String pem) {
        try {
            if (pem.contains("BEGIN RSA PRIVATE KEY")) {
                byte[] pkcs1 = decodePemBlock(pem, "RSA PRIVATE KEY");
                byte[] pkcs8 = convertPkcs1ToPkcs8(pkcs1);
                return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
            }
            byte[] der = decodePemBlock(pem, "PRIVATE KEY");
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (Exception e) {
            throw new IllegalStateException("Invalid RSA private key", e);
        }
    }

    private static byte[] decodePemBlock(String pem, String type) {
        String normalized = pem.replace("\r", "");
        String beginMarker = "-----BEGIN " + type + "-----";
        String endMarker = "-----END " + type + "-----";
        int begin = normalized.indexOf(beginMarker);
        int end = normalized.indexOf(endMarker);
        if (begin < 0 || end < 0) {
            throw new IllegalArgumentException("PEM block for type '" + type + "' not found");
        }
        String base64 = normalized.substring(begin + beginMarker.length(), end).replaceAll("\\s", "");
        return Base64.getDecoder().decode(base64);
    }

    private static byte[] convertPkcs1ToPkcs8(byte[] pkcs1) {
        try {
            byte[] version = new byte[] {0x02, 0x01, 0x00};
            byte[] algorithmIdentifier = new byte[] {
                0x30,
                0x0d,
                0x06,
                0x09,
                0x2a,
                (byte) 0x86,
                0x48,
                (byte) 0x86,
                (byte) 0xf7,
                0x0d,
                0x01,
                0x01,
                0x01,
                0x05,
                0x00,
            };
            byte[] privateKeyOctetString = encodeDerOctetString(pkcs1);
            byte[] innerSequence = concat(version, algorithmIdentifier, privateKeyOctetString);
            return encodeDerSequence(innerSequence);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to convert PKCS#1 key to PKCS#8", e);
        }
    }

    private static byte[] encodeDerSequence(byte[] content) throws IOException {
        return encodeDerStructure((byte) 0x30, content);
    }

    private static byte[] encodeDerOctetString(byte[] content) throws IOException {
        return encodeDerStructure((byte) 0x04, content);
    }

    private static byte[] encodeDerStructure(byte tag, byte[] content) throws IOException {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            baos.write(tag);
            baos.write(encodeDerLength(content.length));
            baos.write(content);
            return baos.toByteArray();
        }
    }

    private static byte[] encodeDerLength(int length) {
        if (length < 0x80) {
            return new byte[] {(byte) length};
        }
        int numBytes = 0;
        int temp = length;
        byte[] buffer = new byte[4];
        while (temp > 0) {
            buffer[buffer.length - 1 - numBytes] = (byte) (temp & 0xFF);
            temp >>= 8;
            numBytes++;
        }
        byte[] result = new byte[1 + numBytes];
        result[0] = (byte) (0x80 | numBytes);
        System.arraycopy(buffer, buffer.length - numBytes, result, 1, numBytes);
        return result;
    }

    private static byte[] concat(byte[]... arrays) throws IOException {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            for (byte[] array : arrays) {
                baos.write(array);
            }
            return baos.toByteArray();
        }
    }

    private static PrivateKey generateEphemeralRsaKey() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair().getPrivate();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to generate ephemeral RSA private key", e);
        }
    }
}

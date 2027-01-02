package de.tum.cit.aet.hephaestus.context.connections.connection.encryption;

import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.platform.security.EncryptionException;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.platform.security.SecurityProperties;
import de.tum.cit.aet.hephaestus.platform.web.DocsSite;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Map;
import java.util.Objects;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Encrypts credential bundles with row identity bound as AES-GCM additional authenticated data. */
@Component
public class CredentialBundleConverter {

    private static final Logger log = LoggerFactory.getLogger(CredentialBundleConverter.class);

    public static final String ALGORITHM_TAG = "aesgcm-v2";
    public static final byte FORMAT_VERSION_V2 = 0x02;

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_LENGTH = 128;
    private static final int GCM_TAG_BYTES = GCM_TAG_LENGTH / Byte.SIZE;
    private static final SecureRandom IV_GENERATOR = new SecureRandom();

    private final Map<Integer, SecretKey> keys;
    private final int activeKeyVersion;
    private final ObjectMapper objectMapper;

    @Autowired
    public CredentialBundleConverter(SecurityProperties properties, ObjectMapper objectMapper) {
        this(
                properties.credentialEncryptionKey(),
                properties.credentialEncryptionKeyVersion(),
                properties.priorCredentialEncryptionKey(),
                properties.priorCredentialEncryptionKeyVersion(),
                objectMapper);
    }

    public CredentialBundleConverter(@Nullable String encryptionKey) {
        this(encryptionKey, 1, null, null, testObjectMapper());
    }

    public CredentialBundleConverter(
            @Nullable String encryptionKey,
            int activeKeyVersion,
            @Nullable String priorCredentialEncryptionKey,
            @Nullable Integer priorKeyVersion) {
        this(encryptionKey, activeKeyVersion, priorCredentialEncryptionKey, priorKeyVersion, testObjectMapper());
    }

    private CredentialBundleConverter(
            @Nullable String encryptionKey,
            int activeKeyVersion,
            @Nullable String priorCredentialEncryptionKey,
            @Nullable Integer priorKeyVersion,
            ObjectMapper objectMapper) {
        if (activeKeyVersion < 1) throw new IllegalArgumentException("Active key version must be positive");
        if ((priorCredentialEncryptionKey == null) != (priorKeyVersion == null)) {
            throw new IllegalArgumentException("Prior key and version must be configured together");
        }
        if (priorKeyVersion != null && priorKeyVersion == activeKeyVersion) {
            throw new IllegalArgumentException("Active and prior key versions must differ");
        }
        this.activeKeyVersion = activeKeyVersion;
        this.objectMapper = objectMapper;
        // As for the system key: a missing key stops the start in every profile.
        if (encryptionKey == null || encryptionKey.isBlank()) {
            // The build's version is not at hand in this constructor, so the link names the release docs.
            throw new IllegalStateException("No credential encryption key. Set"
                    + " hephaestus.security.credential-encryption-key (HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY),"
                    + " as " + DocsSite.ROOT + "admin/secret-custody#keep-the-required-keys-outside-the-cluster"
                    + " describes.");
        }
        SecretKey active = parseKey(encryptionKey, "credential-encryption-key");
        this.keys = priorCredentialEncryptionKey == null
                ? Map.of(activeKeyVersion, active)
                : Map.of(
                        activeKeyVersion,
                        active,
                        Objects.requireNonNull(priorKeyVersion),
                        parseKey(priorCredentialEncryptionKey, "prior-credential-encryption-key"));
        log.info(
                "Enabled credential encryption: activeKeyVersion={}, priorKeyConfigured={}",
                activeKeyVersion,
                priorCredentialEncryptionKey != null);
    }

    public int activeKeyVersion() {
        return activeKeyVersion;
    }

    public byte[] encrypt(CredentialBundle bundle, EncryptionContext ctx) {
        return encryptJson(serialize(bundle), ctx);
    }

    /** Encrypts what {@link #decryptJson} returned under the active key. */
    public byte[] encryptJson(byte[] json, EncryptionContext ctx) {
        return encryptInternal(json, ctx.toAad(), activeKeyVersion);
    }

    public CredentialBundle decrypt(byte[] dbData, EncryptionContext ctx) {
        return decrypt(dbData, ctx, activeKeyVersion);
    }

    public CredentialBundle decrypt(byte[] dbData, EncryptionContext ctx, @Nullable Integer keyVersion) {
        return deserialize(decryptJson(dbData, ctx, keyVersion));
    }

    /** The stored bytes without a look at their type, which can be one that this version does not know. */
    public byte[] decryptJson(byte[] dbData, EncryptionContext ctx, @Nullable Integer keyVersion) {
        if (keyVersion == null) {
            throw new EncryptionException("Credential key version is missing. Run the release database migration.");
        }
        byte version = versionByte(dbData);
        if (version != FORMAT_VERSION_V2) throw unsupportedVersion(version);
        return decryptInternal(dbData, ctx.toAad(), requireKey(keyVersion));
    }

    private byte[] encryptInternal(byte[] plaintext, byte[] aad, int keyVersion) {
        try {
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            byte[] iv = new byte[GCM_IV_LENGTH];
            IV_GENERATOR.nextBytes(iv);
            cipher.init(Cipher.ENCRYPT_MODE, requireKey(keyVersion), new GCMParameterSpec(GCM_TAG_LENGTH, iv));
            cipher.updateAAD(aad);
            byte[] cipherText = cipher.doFinal(plaintext);

            byte[] combined = new byte[1 + iv.length + cipherText.length];
            combined[0] = FORMAT_VERSION_V2;
            System.arraycopy(iv, 0, combined, 1, iv.length);
            System.arraycopy(cipherText, 0, combined, 1 + iv.length, cipherText.length);
            return combined;
        } catch (Exception e) {
            throw new EncryptionException("Credential encryption failed", e);
        }
    }

    private byte[] decryptInternal(byte[] dbData, byte[] aad, SecretKey key) {
        int headerLength = 1 + GCM_IV_LENGTH;
        if (dbData.length < headerLength + GCM_TAG_BYTES) {
            throw new EncryptionException("Credential ciphertext is truncated");
        }
        try {
            byte[] iv = new byte[GCM_IV_LENGTH];
            byte[] cipherText = new byte[dbData.length - headerLength];
            System.arraycopy(dbData, 1, iv, 0, GCM_IV_LENGTH);
            System.arraycopy(dbData, headerLength, cipherText, 0, cipherText.length);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_LENGTH, iv));
            cipher.updateAAD(aad);
            return cipher.doFinal(cipherText);
        } catch (Exception e) {
            throw new EncryptionException("Credential decryption failed", e);
        }
    }

    private static byte versionByte(byte[] dbData) {
        if (dbData.length == 0) throw new EncryptionException("Credential ciphertext is empty");
        return dbData[0];
    }

    private SecretKey requireKey(int version) {
        SecretKey key = keys.get(version);
        if (key == null) {
            throw new MissingCredentialKeyException(
                    "No encryption key configured for credential key version " + version);
        }
        return key;
    }

    private static SecretKey parseKey(String value, String property) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length != 32) {
            throw new IllegalArgumentException("hephaestus.security." + property + " must be exactly 32 UTF-8 bytes");
        }
        return new SecretKeySpec(bytes, "AES");
    }

    private static EncryptionException unsupportedVersion(byte version) {
        return new EncryptionException("Unsupported credential blob version: 0x" + Integer.toHexString(version & 0xFF));
    }

    private byte[] serialize(CredentialBundle bundle) {
        try {
            return objectMapper.writeValueAsBytes(bundle);
        } catch (Exception e) {
            throw new EncryptionException("Failed to serialize credential bundle", e);
        }
    }

    private CredentialBundle deserialize(byte[] json) {
        try {
            return objectMapper.readValue(json, CredentialBundle.class);
        } catch (Exception e) {
            throw new EncryptionException("Failed to deserialize credential bundle", e);
        }
    }

    private static ObjectMapper testObjectMapper() {
        return JsonMapper.builder().findAndAddModules().build();
    }
}

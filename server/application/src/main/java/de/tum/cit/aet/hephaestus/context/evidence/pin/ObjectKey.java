package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.platform.security.SecretBinding;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** One key per reservation. A retried PUT gets a fresh nonce even if the earlier response was lost. */
final class ObjectKey {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int NONCE = 12;
    private static final int TAG = 16;
    static final int CAPACITY = EvidenceObjects.MAX_BYTES - NONCE - TAG;

    private final SecretKeySpec key;

    private ObjectKey(byte[] bytes) {
        if (bytes.length != 32) throw new IllegalArgumentException("Invalid object key");
        key = new SecretKeySpec(bytes, "AES");
    }

    static ObjectKey generate() {
        var bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        try {
            return new ObjectKey(bytes);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ObjectKey value && key.equals(value.key);
    }

    @Override
    public int hashCode() {
        return key.hashCode();
    }

    @Override
    public String toString() {
        return "[redacted]";
    }

    private static SecretBinding binding(long workspace, UUID id) {
        return SecretBinding.of("artifact.object_key", Long.toString(workspace), id.toString());
    }

    byte[] seal(SystemSecrets secrets, long workspace, UUID id) {
        var bytes = key.getEncoded();
        try {
            return secrets.seal(bytes, binding(workspace, id));
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    static ObjectKey open(SystemSecrets secrets, long workspace, UUID id, byte[] sealed) {
        var bytes = secrets.open(sealed, binding(workspace, id));
        try {
            return new ObjectKey(bytes);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    private Cipher cipher(int mode, long workspace, UUID id, byte[] nonce) throws GeneralSecurityException {
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG * 8, nonce, 0, NONCE));
        cipher.updateAAD(ByteBuffer.allocate(24)
                .putLong(workspace)
                .putLong(id.getMostSignificantBits())
                .putLong(id.getLeastSignificantBits())
                .array());
        return cipher;
    }

    String put(EvidenceObjects store, long workspace, UUID id, byte[] bytes) {
        return store.put(workspace, id, encrypt(workspace, id, bytes));
    }

    byte[] encrypt(long workspace, UUID id, byte[] bytes) {
        if (bytes.length == 0 || bytes.length > CAPACITY) throw EvidenceQuery.invalid();
        var nonce = new byte[NONCE];
        RANDOM.nextBytes(nonce);
        try {
            var sealed = new byte[NONCE + bytes.length + TAG];
            System.arraycopy(nonce, 0, sealed, 0, NONCE);
            cipher(Cipher.ENCRYPT_MODE, workspace, id, nonce).doFinal(bytes, 0, bytes.length, sealed, NONCE);
            return sealed;
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Cannot encrypt evidence", failure);
        }
    }

    byte[] get(EvidenceObjects store, long workspace, UUID id, String version, int size) {
        if (size <= 0 || size > CAPACITY) throw EvidenceQuery.invalid();
        return decrypt(workspace, id, store.get(workspace, id, version, NONCE + size + TAG), size);
    }

    byte[] decrypt(long workspace, UUID id, byte[] sealed, int size) {
        if (size <= 0 || size > CAPACITY || sealed.length != NONCE + size + TAG)
            throw new IllegalStateException("Invalid evidence length");
        try {
            return cipher(Cipher.DECRYPT_MODE, workspace, id, sealed).doFinal(sealed, NONCE, sealed.length - NONCE);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Cannot authenticate evidence", failure);
        }
    }
}

package de.tum.cit.aet.hephaestus.connections.connection.encryption;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * AES-GCM Additional Authenticated Data bound to a connection row.
 *
 * <p>Persisted layout:
 * <pre>
 *   "hephaestus-credential-bundle\x1f"
 *   u8(2)
 *   u16_be(len(workspaceId_ascii)) || ascii
 *   u16_be(len(kind))               || utf8
 *   u16_be(len(associatedData))     || utf8
 *   u16_be(len(columnFqn))          || utf8
 * </pre>
 *
 * @param workspaceId Hephaestus workspace primary key
 * @param kind        integration kind for this Connection
 * @param associatedData the text of the row that never changes. It is empty for a credential that was stored before its row
 *     had such a text
 * @param columnFqn   stable column FQN — future-proof against a second encrypted column
 */
public record EncryptionContext(long workspaceId, IntegrationKind kind, String associatedData, String columnFqn) {
    public static final byte SCHEMA_VERSION_V2 = 0x02;

    /** Never change this text. It is authenticated with each stored credential. If it changes, no stored credential can be read. */
    private static final byte[] DOMAIN_SEPARATOR = "hephaestus-credential-bundle".getBytes(StandardCharsets.UTF_8);

    public EncryptionContext {
        if (kind == null) {
            throw new IllegalArgumentException("kind must not be null");
        }
        if (columnFqn == null || columnFqn.isBlank()) {
            throw new IllegalArgumentException("columnFqn must not be blank");
        }
    }

    public static EncryptionContext forConnectionCredentials(
            long workspaceId, IntegrationKind kind, String associatedData) {
        // Never change this text, also if the table or the column gets another name. It is authenticated with each
        // stored credential. If it changes, no stored credential can be read.
        return new EncryptionContext(workspaceId, kind, associatedData, "connection.credentials_encrypted");
    }

    public byte[] toAad() {
        byte[] workspaceBytes = Long.toString(workspaceId).getBytes(StandardCharsets.US_ASCII);
        byte[] kindBytes = kind.name().getBytes(StandardCharsets.UTF_8);
        byte[] associatedBytes = associatedData.getBytes(StandardCharsets.UTF_8);
        byte[] columnBytes = columnFqn.getBytes(StandardCharsets.UTF_8);

        int len = DOMAIN_SEPARATOR.length
                + 1
                + // schema version
                2
                + workspaceBytes.length
                + 2
                + kindBytes.length
                + 2
                + associatedBytes.length
                + 2
                + columnBytes.length;

        ByteBuffer buf = ByteBuffer.allocate(len);
        buf.put(DOMAIN_SEPARATOR);
        buf.put(SCHEMA_VERSION_V2);
        writeLengthPrefixed(buf, workspaceBytes);
        writeLengthPrefixed(buf, kindBytes);
        writeLengthPrefixed(buf, associatedBytes);
        writeLengthPrefixed(buf, columnBytes);
        return buf.array();
    }

    private static void writeLengthPrefixed(ByteBuffer buf, byte[] bytes) {
        if (bytes.length > 0xFFFF) {
            throw new IllegalArgumentException("AAD field exceeds u16 length limit: " + bytes.length);
        }
        buf.putShort((short) bytes.length);
        buf.put(bytes);
    }
}

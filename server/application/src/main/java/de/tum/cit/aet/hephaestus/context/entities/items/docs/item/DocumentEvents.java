package de.tum.cit.aet.hephaestus.context.entities.items.docs.item;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.jspecify.annotations.Nullable;

public final class DocumentEvents {
    public static final ItemKind DOCUMENT = new ItemKind(ItemKind.DOCUMENT);

    public static ItemVersion version(
            @Nullable String title, String contentHash, boolean archived, @Nullable String createdBySubject) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            byte[] content = (frame(title) + frame(contentHash) + archived + frame(createdBySubject))
                    .getBytes(StandardCharsets.UTF_8);
            return new ItemVersion(HexFormat.of().formatHex(digest.digest(content)), null);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required", e);
        }
    }

    /** The digest pins the title, text, author and location. Outline addresses the same text by revision. */
    public static ItemVersion atRevision(ItemVersion digest, @Nullable Long revision) {
        return revision == null ? digest : new ItemVersion("outline:" + revision + ":" + digest.value(), null);
    }

    private static String frame(@Nullable String value) {
        return value == null ? "-1:" : value.length() + ":" + value;
    }

    private DocumentEvents() {}
}

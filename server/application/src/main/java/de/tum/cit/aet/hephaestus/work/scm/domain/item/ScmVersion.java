package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public final class ScmVersion {
    private ScmVersion() {}

    public static ItemVersion pullRequest(String base, String head, String title, @Nullable String body) {
        requireObjectId(base);
        requireObjectId(head);
        return new ItemVersion("scm.pull_request:v1:" + base + ":" + head + ":" + digest(title, body), base);
    }

    /**
     * The pending fence of a pull request whose base is not stored yet: every input of its {@link #pullRequest} version
     * and {@link #withContext} context except the base, and the target branch the base is paired with. A change to any
     * of them changes the fence.
     */
    public static String pullRequestFence(
            String head, @Nullable String target, String title, @Nullable String body, @Nullable ItemVersion context) {
        requireObjectId(head);
        return "scm.pull_request:fence:v1:"
                + digest(head, target, title, body, context == null ? null : context.value());
    }

    public static ItemVersion pullRequestReview(
            String base, String head, String title, @Nullable String body, ReviewContent review) {
        requireObjectId(base);
        requireObjectId(head);
        requireObjectId(review.commit());
        return new ItemVersion(
                "scm.pull_request_review:v1:"
                        + base
                        + ":"
                        + head
                        + ":"
                        + review.commit()
                        + ":"
                        + digest(title, body, review.body(), review.state()),
                base);
    }

    public record ReviewContent(String commit, @Nullable String body, String state) {}

    public static ItemVersion withContext(ItemVersion version, ItemVersion context) {
        reviewedHead(version);
        int last = version.value().lastIndexOf(':');
        return new ItemVersion(
                version.value().substring(0, last + 1) + digest(version.value(), context.value()),
                version.baseVersion());
    }

    public record Parsed(String base, String head, @Nullable String reviewCommit, String digest) {}

    public static Optional<Parsed> parse(ItemVersion version) {
        String[] fields = version.value().split(":", -1);
        if (fields.length < 2
                || !fields[1].equals("v1")
                || !((fields[0].equals(ScmItemEvents.PULL_REQUEST.value()) && fields.length == 5)
                        || (fields[0].equals(ScmItemEvents.PULL_REQUEST_REVIEW.value()) && fields.length == 6)))
            return Optional.empty();
        try {
            requireObjectId(fields[2]);
            requireObjectId(fields[3]);
            if (fields.length == 6) requireObjectId(fields[4]);
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
        if (!fields[fields.length - 1].matches("[0-9a-f]{64}") || !fields[2].equals(version.baseVersion()))
            return Optional.empty();
        return Optional.of(
                new Parsed(fields[2], fields[3], fields.length == 6 ? fields[4] : null, fields[fields.length - 1]));
    }

    public static String reviewedHead(ItemVersion version) {
        return parse(version)
                .map(Parsed::head)
                .orElseThrow(() -> new IllegalArgumentException("Invalid SCM review version"));
    }

    /** The reviewed commit that the text of a version names. The text also holds the base, so it needs no other field. */
    public static Optional<String> headNamedBy(String revision) {
        String[] fields = revision.split(":", -1);
        return parse(new ItemVersion(revision, fields.length > 2 ? fields[2] : null))
                .map(Parsed::head);
    }

    public static ItemVersion ofContentDigest(@Nullable String... content) {
        return new ItemVersion("scm.content:v1:" + digest(content), null);
    }

    private static String digest(@Nullable String... content) {
        MessageDigest hash;
        try {
            hash = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        for (String part : content) {
            hash.update((byte) (part == null ? 0 : 1));
            if (part != null) {
                byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
                hash.update(
                        ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                hash.update(bytes);
            }
        }
        return HexFormat.of().formatHex(hash.digest());
    }

    static String objectId(@Nullable String value) {
        if (value == null || !isObjectId(value)) throw versionUnavailable();
        return value;
    }

    // A pin labels the work with its title, so work without one has no version either.
    static String title(@Nullable String value) {
        if (value == null || value.isBlank()) throw versionUnavailable();
        return value;
    }

    static ItemCaptureException versionUnavailable() {
        return new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "Pinned SCM version is unavailable");
    }

    private static boolean isObjectId(String value) {
        return value.matches("[0-9a-f]{40}|[0-9a-f]{64}");
    }

    private static void requireObjectId(String value) {
        if (!isObjectId(value)) throw new IllegalArgumentException("Invalid Git object id");
    }

    public static String contentHash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

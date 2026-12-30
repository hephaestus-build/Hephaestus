package de.tum.cit.aet.hephaestus.work.outline;

import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailure;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The fields that the mirror reads. A failed read must stop the sweep before it can infer an absence. */
public final class MirrorRead {
    private MirrorRead() {}

    public record Document(
            @Nullable String id,
            @Nullable String collectionId,
            @Nullable String parentDocumentId,
            @Nullable String title,
            @Nullable String url,
            @Nullable String urlId,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            @Nullable Instant publishedAt,
            @Nullable Instant archivedAt,
            @Nullable Instant deletedAt,
            @Nullable Author createdBy,
            @Nullable Author updatedBy,
            @Nullable List<String> collaboratorIds,
            @Nullable BigDecimal revision,
            @Nullable String text) {
        public @Nullable Long number() {
            if (revision == null || revision.signum() < 0) return null;
            try {
                return revision.longValueExact();
            } catch (ArithmeticException malformed) {
                return null;
            }
        }

        @Override
        public String toString() {
            return "Document[redacted]";
        }
    }

    public record Author(@Nullable String id, @Nullable String name) {}

    public record Node(
            @Nullable String id,
            @Nullable String title,
            @Nullable String url,
            @Nullable List<Node> children) {}

    public static List<OutlineContent.Entry> catalog(OutlineContent.Catalog answer) {
        return switch (answer) {
            case OutlineContent.Entries rows -> rows.entries();
            case OutlineContent.Failed failed -> throw failure(failed);
        };
    }

    public static @Nullable String text(OutlineContent.Content answer) {
        return switch (answer) {
            case OutlineContent.Text text -> text.value();
            case OutlineContent.Absent ignored -> null;
            case OutlineContent.Failed failed -> throw failure(failed);
        };
    }

    public static List<Document> documents(OutlineContent.Content answer) {
        return JsonMapper.shared().readValue(Objects.requireNonNull(text(answer)), new TypeReference<>() {});
    }

    public static List<Node> tree(OutlineContent.Content answer) {
        return JsonMapper.shared().readValue(Objects.requireNonNull(text(answer)), new TypeReference<>() {});
    }

    public static Optional<Document> document(OutlineContent.Content answer) {
        return Optional.ofNullable(text(answer))
                .map(value -> JsonMapper.shared().readValue(value, Document.class));
    }

    private static Failure failure(OutlineContent.Failed failed) {
        return failed.temporary() ? new Outage(failed.reason()) : new Failure(failed.reason());
    }

    public static class Failure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private Failure(String reason) {
            super(reason);
        }
    }

    private static final class Outage extends Failure implements TransientFailure {
        private static final long serialVersionUID = 1L;

        private Outage(String reason) {
            super(reason);
        }
    }
}

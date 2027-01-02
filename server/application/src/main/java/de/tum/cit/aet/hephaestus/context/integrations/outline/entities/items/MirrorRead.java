package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items;

import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Document;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailure;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The fields that the mirror reads. A failed read must stop the sweep before it can infer an absence. */
public final class MirrorRead {
    private MirrorRead() {}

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
            case OutlineContent.Document ignored -> throw new Failure("Expected Outline text");
            case OutlineContent.Listing ignored -> throw new Failure("Expected Outline text");
            case OutlineContent.Absent ignored -> null;
            case OutlineContent.Failed failed -> throw failure(failed);
        };
    }

    public static List<Document> documents(OutlineContent.Content answer) {
        return switch (answer) {
            case OutlineContent.Listing listing -> listing.documents();
            case OutlineContent.Failed failed -> throw failure(failed);
            default -> throw new Failure("Expected an Outline document listing");
        };
    }

    public static List<Node> tree(OutlineContent.Content answer) {
        return JsonMapper.shared().readValue(Objects.requireNonNull(text(answer)), new TypeReference<>() {});
    }

    public static Optional<Document> document(OutlineContent.Content answer) {
        return switch (answer) {
            case Document document -> Optional.of(document);
            case OutlineContent.Absent ignored -> Optional.empty();
            case OutlineContent.Failed failed -> throw failure(failed);
            default -> throw new Failure("Expected an Outline document");
        };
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

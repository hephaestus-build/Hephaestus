package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Server;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.ImageRead;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Document;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.DocumentUser;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The requests for a single authenticated Outline team. No request accepts an origin or credential. */
public final class OutlineRequests {
    private OutlineRequests() {}

    public static final Read<Receiver, Server> AUTH = new Read<>("auth.info");
    public static final Read<UUID, Optional<Document>> DOCUMENT = new Read<>("documents.info");
    public static final Read<UUID, List<DocumentUser>> USERS = new Read<>("documents.users");
    public static final Read<UUID, Optional<Comment>> COMMENT = new Read<>("comments.info");
    public static final Read<UUID, List<OutlineContent.Comment>> COMMENTS = new Read<>("comments.list");

    public record Attachment(UUID id, ConnectionVersion version) {}

    public static final Read<Attachment, ImageRead> IMAGE = new Read<>("attachments.redirect");
    public static final Set<Read<?, ?>> READS = Set.of(AUTH, DOCUMENT, USERS, COMMENT, COMMENTS, IMAGE);

    public static final Change<Create, Boolean> CREATE = new Change<>("comments.create");
    public static final Change<Update, Boolean> UPDATE = new Change<>("comments.update");
    public static final Change<Delete, Boolean> DELETE = new Change<>("comments.delete");
    public static final Change<Reaction, Boolean> REACT = new Change<>("comments.add_reaction");
    public static final Change<Reaction, Boolean> UNREACT = new Change<>("comments.remove_reaction");
    public static final Change<UUID, Boolean> RESOLVE = new Change<>("comments.resolve");
    public static final Change<UUID, Boolean> UNRESOLVE = new Change<>("comments.unresolve");

    public record Comment(
            String id,
            String documentId,
            @Nullable String parentCommentId,
            String createdById,
            String text,
            @Nullable String anchorText,
            boolean resolved,
            boolean mentioned,
            Map<String, Set<String>> reactions) {
        @Override
        public String toString() {
            return "Comment[redacted]";
        }
    }

    public record Anchor(String anchorText, String anchorPrefix, String anchorSuffix) {
        @Override
        public String toString() {
            return "Anchor[redacted]";
        }
    }

    public record Create(
            UUID id,
            UUID documentId,
            Optional<UUID> parentCommentId,
            Optional<Anchor> anchor,
            List<String> paragraphs) {
        public Create {
            if (parentCommentId.isPresent() == anchor.isPresent())
                throw new IllegalArgumentException("Expected a parent comment or a passage");
            paragraphs = List.copyOf(paragraphs);
        }

        @Override
        public String toString() {
            return "Create[redacted]";
        }
    }

    public record Update(UUID id, List<String> paragraphs) {
        public Update {
            paragraphs = List.copyOf(paragraphs);
        }

        @Override
        public String toString() {
            return "Update[redacted]";
        }
    }

    public record Delete(UUID id, boolean reply) {}

    public record Reaction(UUID id, String emoji) {}
}

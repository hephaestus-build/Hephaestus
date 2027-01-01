package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.context.WorkspaceScmProjection;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.evidence.SourceKind;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

public final class ReviewThreadContentSource {
    private ReviewThreadContentSource() {}

    public static final SourceKind KIND = new SourceKind("scm.review-threads");

    public static ObjectNode occasionDecision(StoredReview review, Instant observedAt) {
        ObjectNode node = decision(review);
        node.put("observedAt", observedAt.toString());
        return node;
    }

    private static ObjectNode decision(StoredReview review) {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("nativeId", review.nativeId());
        node.put("state", review.decision().name());
        if (review.dismissed()) {
            node.put("dismissed", true);
        }
        String author = login(review.author());
        if (author != null) {
            node.put("author", author);
            if (review.author() != null && review.author().getType() == ProviderUser.Type.BOT) {
                node.put("bot", true);
            }
        }
        if (review.author() != null) {
            node.put("authorId", review.author().getNativeId());
        }
        if (review.commit() != null) {
            node.put("commitId", review.commit());
        }
        if (review.updatedAt() != null) {
            node.put("updatedAt", review.updatedAt().toString());
        }
        // Keep raw dates so the review can order each reviewer's decisions.
        if (review.submittedAt() != null) {
            node.put("submittedAt", review.submittedAt().toString());
        }
        if (!isBlank(review.body())) {
            node.put("body", review.body());
            flagMarker(node);
        }
        return node;
    }

    /**
     * A reviewer who refuses: the decision's state stays in its place, with nothing that leads to its author. A body
     * becomes the neutral marker. Without its author and time a decision cannot be placed, so the source is partial
     * even when the decision has no body.
     */
    private static void flagMarker(ObjectNode node) {
        if (node.path("body").asString("").contains(WorkspaceScmProjection.HEPHAESTUS_MARKER))
            node.put("quotesHephaestusMarker", true);
    }

    private static boolean isBlank(@Nullable String text) {
        return text == null || text.isBlank();
    }

    private static @Nullable String login(@Nullable ProviderUser user) {
        if (user == null) {
            return null;
        }
        String login = user.getLogin();
        return (login != null && !login.isBlank()) ? login : null;
    }
}

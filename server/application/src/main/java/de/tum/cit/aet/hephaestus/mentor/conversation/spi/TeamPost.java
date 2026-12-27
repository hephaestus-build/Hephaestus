package de.tum.cit.aet.hephaestus.mentor.conversation.spi;

import de.tum.cit.aet.hephaestus.platform.persistence.StorableText;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * One message of Hephaestus for the discussion of a team review. A post that no discussion may hold cannot be built.
 *
 * @param requestId what asked for the message: the mentor request, or the event of an ending that opened none
 * @param sources everything that the message rests on, cited or not, each at an ordinal of its own. A citation names a
 *     source by that ordinal. The database redacts the message when a source goes.
 */
public record TeamPost(
        long workspaceId,
        UUID teamId,
        UUID reviewId,
        UUID requestId,
        TeamMessageKind kind,
        Content content,
        List<Source> sources) {

    public TeamPost {
        sources = List.copyOf(sources);
        var ordinals = sources.stream().map(Source::ordinal).collect(Collectors.toSet());
        require(ordinals.size() == sources.size(), "two sources share an ordinal");
        require(kind == TeamMessageKind.REVIEW_FEEDBACK, "only review feedback can be posted");
        switch (content) {
            case NotComposed() ->
                require(
                        kind == TeamMessageKind.REVIEW_FEEDBACK && sources.isEmpty(),
                        "only review feedback is posted without content, and it rests on nothing");
            case Composed composed -> {
                // Redaction finds a message through its sources, so content without one would outlive what it quotes.
                require(sources.stream().anyMatch(Source::cited), "a composed message cites a source");
            }
        }
    }

    public sealed interface Content {}

    /** Hephaestus wrote nothing for the review: the discussion shows a fixed line. */
    public record NotComposed() implements Content {}

    /** @param body untrusted Markdown */
    public record Composed(String body) implements Content {
        public Composed {
            require(!body.isBlank(), "a composed message has a body");
            requireStorable(body);
        }
    }

    /** @param anchor where a cited result points in the work */
    public record Source(
            int ordinal,
            TeamMessageSourceKind kind,
            UUID id,
            String revision,
            Instant at,
            boolean cited,
            @Nullable Anchor anchor) {}

    public record Anchor(UUID snapshotId, String elementId) {}

    private static void requireStorable(String text) {
        require(StorableText.isStorable(text), "a message holds only text that is stored as it is");
    }

    private static void require(boolean holds, String rule) {
        if (!holds) throw new IllegalArgumentException(rule);
    }
}

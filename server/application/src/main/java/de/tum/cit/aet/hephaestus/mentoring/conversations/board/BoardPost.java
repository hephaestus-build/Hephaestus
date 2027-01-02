package de.tum.cit.aet.hephaestus.mentoring.conversations.board;

import de.tum.cit.aet.hephaestus.platform.web.StorableText;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The feedback of one board review, as its commit writes it. Feedback that rests on nothing cannot be built, because the
 * database deletes it through its sources.
 *
 * @param requestId names the run that wrote it
 * @param body untrusted Markdown
 * @param reviews the reviews that the call read: this one and, where it read one, the previous
 * @param sources what the feedback rests on, cited or not, in the order that the call read it
 */
public record BoardPost(
        long workspaceId,
        long boardId,
        UUID reviewId,
        UUID requestId,
        String body,
        Set<UUID> reviews,
        List<Source> sources) {
    public BoardPost {
        reviews = Set.copyOf(reviews);
        sources = List.copyOf(sources);
        require(!body.isBlank() && StorableText.isStorable(body), "feedback has text that is stored as it is");
        require(reviews.contains(reviewId), "feedback rests on its own review");
        require(sources.stream().anyMatch(Source::cited), "feedback cites a Finding");
    }

    /** The versions of Findings that the feedback rests on. */
    public List<UUID> findings() {
        return sources.stream()
                .filter(source -> source.kind() == Kind.FINDING)
                .map(Source::id)
                .toList();
    }

    /** @param cited whether the feedback cites the Finding, or only rests on the row */
    public record Source(Kind kind, UUID id, boolean cited) {
        public Source {
            require(kind == Kind.FINDING || !cited, "feedback cites only Findings");
        }
    }

    public enum Kind {
        /** A version of a Finding. */
        FINDING,
        /** A version of the board, as its sender stored it. */
        BOARD_VERSION
    }

    /** Names no content, which a log or a failure message must not hold. */
    @Override
    public String toString() {
        return "BoardPost[review=" + reviewId + "]";
    }

    private static void require(boolean holds, String rule) {
        if (!holds) throw new IllegalArgumentException(rule);
    }
}

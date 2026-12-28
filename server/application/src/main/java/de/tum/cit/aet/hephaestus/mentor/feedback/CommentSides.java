package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import org.jspecify.annotations.Nullable;

public final class CommentSides {
    private CommentSides() {}

    public static CommentAnchor.@Nullable Side forComment(@Nullable CitationSide side) {
        return switch (side) {
            case null -> null;
            case OLD -> CommentAnchor.Side.OLD;
            case NEW -> CommentAnchor.Side.NEW;
        };
    }

    public static @Nullable CitationSide forCitation(CommentAnchor.@Nullable Side side) {
        return switch (side) {
            case null -> null;
            case OLD -> CitationSide.OLD;
            case NEW -> CitationSide.NEW;
        };
    }
}

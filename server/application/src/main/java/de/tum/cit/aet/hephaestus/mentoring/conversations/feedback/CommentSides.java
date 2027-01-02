package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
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
}

package de.tum.cit.aet.hephaestus.context.commands.spi;

import org.jspecify.annotations.Nullable;

public record CommentAnchor(
        String path,
        @Nullable Integer startLine,
        @Nullable Integer endLine,
        @Nullable Side side) {
    public enum Side {
        OLD,
        NEW
    }

    public CommentAnchor {

        if (path.isBlank()
                || (startLine != null && startLine <= 0)
                || (endLine != null && endLine <= 0)
                || (startLine != null && endLine != null && startLine > endLine))
            throw new IllegalArgumentException("Invalid feedback anchor");
    }

    public boolean ranged() {
        return startLine != null && endLine != null && startLine < endLine;
    }
}

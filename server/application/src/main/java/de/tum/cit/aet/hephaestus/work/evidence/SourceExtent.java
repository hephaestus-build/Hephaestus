package de.tum.cit.aet.hephaestus.work.evidence;

import org.jspecify.annotations.Nullable;

/** What a capture says about how much of the work its sender put in. A sender names only a {@link CapturedExtent}. */
public enum SourceExtent {
    WHOLE_PAGE,
    PART_OF_PAGE,
    /** The sender could say it and did not. It never reads as the whole page. */
    NOT_KNOWN;

    public static SourceExtent of(@Nullable CapturedExtent sent) {
        if (sent == null) return NOT_KNOWN;
        return switch (sent) {
            case WHOLE_PAGE -> WHOLE_PAGE;
            case PART_OF_PAGE -> PART_OF_PAGE;
        };
    }
}

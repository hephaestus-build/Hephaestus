package de.tum.cit.aet.hephaestus.context.entities.items.evidence;

import com.fasterxml.jackson.annotation.JsonCreator;

/** How much of the page the sender included, independently of how much a Run reads. */
public enum CapturedExtent {
    /** The whole page. It says nothing about the other pages of the file. */
    WHOLE_PAGE,
    /** Less than the page. Nothing is known about the rest. */
    PART_OF_PAGE;

    /** Reads a name only: Jackson takes a number as a position in this list when no creator says otherwise. */
    @JsonCreator
    static CapturedExtent named(String name) {
        return valueOf(name);
    }
}

package de.tum.cit.aet.hephaestus.learning;

import org.springframework.modulith.NamedInterface;

/** Where the words of a resource are. */
@NamedInterface(name = "entries", propagate = false)
public enum LearningSource {
    /** Written here. */
    PAGE,
    /** At a web address. The server never fetches it. */
    WEB,
    /** In an item of Context. Learning keeps only the pointer, and only a reader who can open the item gets it. */
    ITEM
}

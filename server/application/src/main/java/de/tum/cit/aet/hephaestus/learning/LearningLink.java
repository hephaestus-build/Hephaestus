package de.tum.cit.aet.hephaestus.learning;

import org.springframework.modulith.NamedInterface;

/** What can name an entry of Learning. */
@NamedInterface(name = "entries", propagate = false)
public enum LearningLink {
    /** A question of a Workflow rests on it, or it helps with the answers. */
    CRITERION,
    /** A Finding rests on it, or it helps with what the Finding says. */
    FINDING
}

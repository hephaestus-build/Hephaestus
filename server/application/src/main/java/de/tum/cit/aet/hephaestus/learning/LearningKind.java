package de.tum.cit.aet.hephaestus.learning;

import org.springframework.modulith.NamedInterface;

/** What an entry of Learning is for: what someone can do, what someone does to get there, or what explains it. */
@NamedInterface(name = "entries", propagate = false)
public enum LearningKind {
    OUTCOME,
    ACTIVITY,
    RESOURCE
}

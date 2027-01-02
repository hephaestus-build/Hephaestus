package de.tum.cit.aet.hephaestus.learning;

import org.springframework.modulith.NamedInterface;

/** If people see an entry of Learning. A draft was never published. An archived entry opens only from what names it. */
@NamedInterface(name = "entries", propagate = false)
public enum LearningState {
    DRAFT,
    ACTIVE,
    ARCHIVED
}

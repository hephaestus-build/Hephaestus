package de.tum.cit.aet.hephaestus.learning;

import org.springframework.modulith.NamedInterface;

/**
 * The type of an entry. It never changes. The types have one order, and an entry helps only with an entry of a lower
 * level, so that no two entries can help with each other.
 */
@NamedInterface(name = "entries", propagate = false)
public enum LearningType {
    COMPETENCY(LearningKind.OUTCOME, 0),
    LEARNING_OUTCOME(LearningKind.OUTCOME, 1),
    ACTIVITY(LearningKind.ACTIVITY, 2),
    /** What the team works by. Only its words can be the basis of a criterion. */
    PRACTICE(LearningKind.RESOURCE, 3),
    GUIDE(LearningKind.RESOURCE, 4),
    EXAMPLE(LearningKind.RESOURCE, 4),
    CASE(LearningKind.RESOURCE, 4);

    private final LearningKind kind;
    private final int level;

    LearningType(LearningKind kind, int level) {
        this.kind = kind;
        this.level = level;
    }

    public LearningKind kind() {
        return kind;
    }

    public boolean canHelpWith(LearningType other) {
        return level > other.level;
    }
}

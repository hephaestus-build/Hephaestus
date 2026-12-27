package de.tum.cit.aet.hephaestus.practices.version;

import org.jspecify.annotations.Nullable;

/** What a version changes in the one that it is compared with. The most important change counts. */
public enum PracticeChange {
    NONE,
    /**
     * What people read beside the result (what good looks like, going well, the visual and the guide), the line notes
     * or when a review starts. It takes effect at once and needs no test.
     */
    BESIDE_THE_CHECK,
    /** Only who reviews. It takes effect at once, and the same reviewer again undoes it. */
    REVIEWER,
    /** What a review reads and judges. The name and why it matters belong to it, because a review reads both. */
    CHECK;

    /** What a version holds. Its definition is compared after {@link SourceContractPins#comparable}. */
    public record Content(
            PracticeDefinition definition, @Nullable WorkflowPin workflow) {}

    public static PracticeChange between(Content before, Content after) {
        if (before.equals(after)) return NONE;
        boolean samePackage = before.workflow() == null
                ? after.workflow() == null
                : before.workflow().equals(after.workflow());
        if (!samePackage || after.definition().changesCriteriaOf(before.definition())) return CHECK;
        return after.definition().reviewedBy().equals(before.definition().reviewedBy()) ? BESIDE_THE_CHECK : REVIEWER;
    }
}

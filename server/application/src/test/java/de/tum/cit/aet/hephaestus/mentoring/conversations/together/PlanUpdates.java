package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Became;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Told;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Update;
import java.util.List;
import java.util.UUID;

/** What a review says about a Finding, for tests of the plan. Each call is a new version of the Finding. */
public final class PlanUpdates {
    private PlanUpdates() {}

    /** A minor Finding without a place or a name. */
    public static Update said(UUID finding, Told... people) {
        return said(finding, List.of(), people);
    }

    public static Update said(UUID finding, List<String> names, Told... people) {
        return said(finding, List.of(), names, people);
    }

    static Update said(UUID finding, List<Where> where, List<String> names, Told... people) {
        return of(finding, Became.SAID, "MINOR", where, names, people);
    }

    /** A version that is stored, so that its words can be read. */
    public static Update stored(UUID finding, UUID version, Told... people) {
        return new Update(finding, version, Became.SAID, "MAJOR", List.of(people), List.of(), List.of());
    }

    static Update serious(UUID finding, Told... people) {
        return of(finding, Became.SAID, "MAJOR", List.of(), List.of(), people);
    }

    /** Something that the person did well. */
    static Update strength(UUID finding, Told... people) {
        return Update.strength(finding, UUID.randomUUID(), List.of(people), "The change has a test.", List.of());
    }

    static Update changed(UUID finding, Told... people) {
        return of(finding, Became.CHANGED, "MINOR", List.of(), List.of(), people);
    }

    public static Update gone(UUID finding, Became became) {
        return Update.gone(finding, UUID.randomUUID(), became);
    }

    private static Update of(
            UUID finding, Became became, String severity, List<Where> where, List<String> names, Told... people) {
        return new Update(finding, UUID.randomUUID(), became, severity, List.of(people), where, names);
    }
}

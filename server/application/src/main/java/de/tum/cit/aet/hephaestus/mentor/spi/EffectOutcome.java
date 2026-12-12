package de.tum.cit.aet.hephaestus.mentor.spi;

/** How a transport ended an effect. A retry is the outbox's own next attempt, never an outcome. */
public sealed interface EffectOutcome {
    record Delivered(String providerRef) implements EffectOutcome {}

    record Refused(String reason) implements EffectOutcome {}

    record Unconfirmed() implements EffectOutcome {}

    record Expired() implements EffectOutcome {}

    /**
     * A restore check found the post in Slack after a backup restore lost the action's own result. The delivery is
     * recorded with {@code postTs} and no shown set, because Slack shows the lost interval's text.
     */
    record FoundOnRestore(String postTs) implements EffectOutcome {}
}

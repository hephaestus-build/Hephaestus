package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.platform.runtime.ContinuingLifecycle;
import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.modulith.NamedInterface;

/**
 * Whether a practice is in use. A draft practice exists to be tried: no event, schedule, scan or request selects it,
 * and only workspace admins see it (ADR 0118 decision 7). A draft can be put in use. A stopped practice is in use too:
 * everyone still sees it and its results, but Hephaestus starts no review of it and sends no feedback from it until an
 * admin resumes it. A practice in use never becomes a draft again, because it can have results.
 */
@NamedInterface(name = "practice", propagate = false)
@Schema(name = "PracticeState")
@ContinuingLifecycle("An admin can always stop a practice in use and resume it.")
public enum PracticeState implements Lifecycle<PracticeState> {
    ACTIVE,
    STOPPED,
    DRAFT;

    @Override
    public boolean canTransitionTo(PracticeState next) {
        return switch (this) {
            case DRAFT, STOPPED -> next == ACTIVE;
            case ACTIVE -> next == STOPPED;
        };
    }
}

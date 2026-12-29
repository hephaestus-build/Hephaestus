package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import java.util.Set;

/**
 * Whether work may go on, from {@link ServingRequest#answer()}. It holds for the facts of the request and for no time
 * after them: who starts, stores or sends asks again.
 */
public sealed interface ServingAnswer {
    /** The work may go on, on a model of one of these kinds. Never empty. */
    record Go(Set<DataHandlingTier> models) implements ServingAnswer {
        public Go {
            models = Set.copyOf(models);
            if (models.isEmpty()) throw new IllegalArgumentException("Work that may go on needs a kind of model");
        }
    }

    /** The work may not go on now. It can go on later, so its owner keeps it and asks again. */
    record Wait(WaitReason reason) implements ServingAnswer {}

    /** The work may never go on. A new request can get another answer. */
    sealed interface End extends ServingAnswer {}

    /** An end with a reason that every reader of the work may see. It does not say whom the reason concerns. */
    record Ended(EndReason reason) implements End {}

    /**
     * An end because of what these people chose for AI, or because they chose nothing. That is their private fact, and no
     * {@link EndReason} carries it. Tell the reason only to an account in {@code people}. Every other reader learns only
     * that the work ended. Do not log it.
     */
    record PrivateEnd(PrivateReason reason, Set<Long> people) implements End {
        public PrivateEnd {
            people = Set.copyOf(people);
        }

        /** Names neither the reason nor the people, because a log line can hold it. */
        @Override
        public String toString() {
            return "PrivateEnd";
        }
    }

    enum WaitReason {
        /** The workspace is paused. */
        PAUSED,
        /** The workspace is closing, which can still be taken back. */
        CLOSING,
        /** Somebody changes the rights of a person now. Only {@link Members#mayServeHeld} says so. Ask again in a second. */
        BUSY
    }

    /** The strongest reason first: an answer names the first one that holds. */
    enum EndReason {
        WORKSPACE_GONE,
        /** The workspace has practices off for a review. */
        SWITCHED_OFF,
        /** Board reviews are off in the workspace, so no model may read a board. */
        BOARD_REVIEWS_OFF,
        /** The person's account is being removed, or is removed. */
        PERSON_GONE,
        /** The owner cannot identify whose words a source holds. */
        UNATTRIBUTED,
        /** The person's account is blocked, or nobody has signed in to it and the work needs somebody who did. */
        NOT_ACTIVE,
        NOT_A_MEMBER,
        /** The person left the workspace after the request. They may have joined again. */
        LEFT_SINCE,
        /** An admin hid the person, so no review of theirs starts. */
        NOT_REVIEWED
    }

    enum PrivateReason {
        NO_AI,
        /** The work needs the person's AI choice, and they have made none. */
        CHOOSE_FIRST
    }
}

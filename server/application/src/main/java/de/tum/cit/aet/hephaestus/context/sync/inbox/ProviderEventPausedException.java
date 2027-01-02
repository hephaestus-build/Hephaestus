package de.tum.cit.aet.hephaestus.context.sync.inbox;

/** Rolls back a step of a workspace that was paused after the claim. The event waits for the resume. */
final class ProviderEventPausedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    ProviderEventPausedException() {
        super("workspace-paused");
    }
}

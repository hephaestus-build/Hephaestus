package de.tum.cit.aet.hephaestus.context.connections.cleanup;

public enum ProviderResourceOperationState {
    REGISTERING,
    PENDING,
    CHECKING,
    DISPATCHING,
    AWAITING_CONFIRMATION,
    NEEDS_AUTHORIZATION,
    CONFIRMATION_REQUIRED
}

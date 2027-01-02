package de.tum.cit.aet.hephaestus.context.actions.spi;

public enum FeedbackSendAction {
    POST,
    // Ended actions retain their operation in history.
    EDIT,
    READBACK,
    RETRACT;
}

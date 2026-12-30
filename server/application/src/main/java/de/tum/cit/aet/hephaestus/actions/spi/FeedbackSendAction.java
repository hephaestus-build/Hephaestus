package de.tum.cit.aet.hephaestus.actions.spi;

public enum FeedbackSendAction {
    POST,
    // Ended actions retain their operation in history.
    EDIT,
    READBACK,
    RETRACT;
}

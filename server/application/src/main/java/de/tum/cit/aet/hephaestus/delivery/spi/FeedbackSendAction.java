package de.tum.cit.aet.hephaestus.delivery.spi;

public enum FeedbackSendAction {
    POST,
    // Ended actions retain their operation in history.
    EDIT,
    READBACK,
    RETRACT;
}

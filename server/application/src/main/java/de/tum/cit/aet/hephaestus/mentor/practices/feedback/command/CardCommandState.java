package de.tum.cit.aet.hephaestus.mentor.practices.feedback.command;

import de.tum.cit.aet.hephaestus.core.Lifecycle;

/** A command is pending until its effect settles it as done or refused; a settled command does not change. */
public enum CardCommandState implements Lifecycle<CardCommandState> {
    PENDING,
    DONE,
    REFUSED;

    @Override
    public boolean canTransitionTo(CardCommandState next) {
        return this == PENDING && next != PENDING;
    }
}

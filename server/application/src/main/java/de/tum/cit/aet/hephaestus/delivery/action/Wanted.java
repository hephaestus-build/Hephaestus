package de.tum.cit.aet.hephaestus.delivery.action;

/** What an action wants at the provider. An action never says "nothing to do": its owner cancels it instead. */
public enum Wanted {
    /** The effect is there: a post, an issue, a changed comment, a membership. */
    PRESENT,
    /** What Hephaestus wrote is no longer there. */
    GONE
}

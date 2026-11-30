package de.tum.cit.aet.hephaestus.mentor.spi;

/** Whether a model route is admitted for an attempt, and the route to freeze when it is. */
public sealed interface RouteAdmission {
    record Admitted(FrozenRoute route) implements RouteAdmission {}

    /** Refused for the reason {@code code}; the attempt ends {@code NOT_ADMITTED}. */
    record Refused(String code) implements RouteAdmission {}
}

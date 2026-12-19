package de.tum.cit.aet.hephaestus.agentruns.run.personal;

/** What admitting a new personal attempt decided. */
public sealed interface PersonalAdmission {
    /** The attempt runs on this route for its whole life, a reclaim included. */
    record Admitted(PersonalRoute route) implements PersonalAdmission {}

    /** The attempt does not start; {@code reason} is never {@link PersonalReadiness#READY}. */
    record Refused(PersonalReadiness reason) implements PersonalAdmission {
        public Refused {
            if (reason == PersonalReadiness.READY) throw new IllegalArgumentException("A refusal needs a reason");
        }
    }
}

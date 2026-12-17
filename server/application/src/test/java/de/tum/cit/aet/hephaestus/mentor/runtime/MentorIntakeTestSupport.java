package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.spi.Admission;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressEnvelope;
import de.tum.cit.aet.hephaestus.mentor.spi.Producer;

/** Admits a question in a test from outside the runtime's package. */
public final class MentorIntakeTestSupport {
    private MentorIntakeTestSupport() {}

    /** Admits on the mentor's route, which the instance does not choose yet. Needs the caller's transaction. */
    public static Admission admitToMentor(MentorIntake intake, IngressEnvelope envelope) {
        return intake.admit(envelope, Producer.MENTOR);
    }
}

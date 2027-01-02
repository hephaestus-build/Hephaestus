package de.tum.cit.aet.hephaestus.plans.programs;

import de.tum.cit.aet.hephaestus.plans.programs.PersonProgram.OwnStep;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramDocument.AroundStep;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramDocument.Moment;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramDocument.Step;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/** One invented program for the tests of this package: two steps and a moment three days before each. */
final class ProgramFixtures {
    static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    static final LocalDate START = LocalDate.of(2027, 1, 4);
    static final LocalDate END = LocalDate.of(2027, 2, 14);
    static final Step MERGED = new Step("merged", "First change merged", LocalDate.of(2027, 1, 15), null);
    static final Step RELEASE = new Step("release", "Release others can try", LocalDate.of(2027, 2, 5), null);

    private ProgramFixtures() {}

    static ProgramDocument program() {
        return program(List.of(MERGED, RELEASE), List.of(before("merged", 3), before("release", 3)));
    }

    static ProgramDocument program(List<Step> steps, List<Moment> moments) {
        return new ProgramDocument(
                "First release", "Ship a first version that others can try.", START, END, BERLIN, steps, moments);
    }

    static Moment before(String step, int days) {
        return new AroundStep(
                "before-" + step, step, BigDecimal.valueOf(-days), LocalTime.of(9, 0), "Find the smallest next step.");
    }

    static PersonProgram yes(Map<String, OwnStep> steps) {
        return new PersonProgram(START, null, true, steps);
    }

    /** Nine o'clock in Berlin, in winter. */
    static Instant nine(String date) {
        return Instant.parse(date + "T08:00:00Z");
    }
}

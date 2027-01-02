package de.tum.cit.aet.hephaestus.plans.programs;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * When the moments of a program come due for one person. Nothing stores this result ahead of time. Thus, a changed program
 * needs no new schedule.
 */
public final class ProgramSchedule {
    private ProgramSchedule() {}

    /**
     * @param occasion names this moment once for this person and program. It stays the same when a step moves, so one
     *     moment never speaks twice.
     * @param step the step that the moment belongs to, if any
     */
    record DueMoment(
            String occasion, String moment, @Nullable String step, Instant at) {}

    /** The moments of the whole program for this person, the earliest first. */
    static List<DueMoment> moments(ProgramDocument program, PersonProgram person) {
        LocalDate first = begins(program, person);
        var due = new ArrayList<DueMoment>();
        for (var moment : program.moments()) {
            switch (moment) {
                case ProgramDocument.AroundStep around -> {
                    LocalDate day = dueOn(program, person, around.step())
                            .plusDays(around.days().longValueExact());
                    // The person's own later days can pass the end of the program. The program's own dates cannot.
                    LocalDate shared = day.minusDays(person.step(around.step()).daysLater());
                    if (!day.isBefore(first) && !shared.isAfter(program.endsOn())) {
                        due.add(new DueMoment(around.key(), around.key(), around.step(), at(program, day, moment)));
                    }
                }
                case ProgramDocument.Weekly weekly -> {
                    for (LocalDate day = first.with(TemporalAdjusters.nextOrSame(weekly.day()));
                            !day.isAfter(program.endsOn());
                            day = day.plusWeeks(1)) {
                        due.add(new DueMoment(weekly.key() + "@" + day, weekly.key(), null, at(program, day, moment)));
                    }
                }
            }
        }
        due.sort(Comparator.comparing(DueMoment::at).thenComparing(DueMoment::occasion));
        return List.copyOf(due);
    }

    /** The due date of a step for this person, with their own later days. */
    public static LocalDate dueOn(ProgramDocument program, PersonProgram person, String key) {
        var step = program.steps().stream()
                .filter(candidate -> candidate.key().equals(key))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("The program has no step " + key));
        LocalDate date = step.dueOn() != null
                ? step.dueOn()
                : begins(program, person)
                        .plusDays(Objects.requireNonNull(step.dueAfterDays()).longValueExact());
        return date.plusDays(person.step(key).daysLater());
    }

    /** Somebody who is added in week three gets as many days for each step as somebody who was there from the start. */
    private static LocalDate begins(ProgramDocument program, PersonProgram person) {
        LocalDate there = later(program.startsOn(), person.joinedOn());
        return person.addedOn() == null ? there : later(there, person.addedOn());
    }

    private static LocalDate later(LocalDate one, LocalDate other) {
        return one.isAfter(other) ? one : other;
    }

    private static Instant at(ProgramDocument program, LocalDate day, ProgramDocument.Moment moment) {
        return day.atTime(moment.time()).atZone(program.timeZone()).toInstant();
    }
}

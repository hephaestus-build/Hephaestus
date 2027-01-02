package de.tum.cit.aet.hephaestus.plans.definitions;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * When the moments of a plan come due for one person. Nothing stores this result ahead of time. Thus, a changed plan
 * needs no new schedule.
 */
public final class PlanSchedule {
    private PlanSchedule() {}

    /**
     * @param occasion names this moment once for this person and plan. It stays the same when a milestone moves, so one
     *     moment never speaks twice.
     * @param milestone the milestone that the moment belongs to, if any
     */
    record DueMoment(
            String occasion, String moment, @Nullable String milestone, Instant at) {}

    /** The moments of the whole plan for this person, the earliest first. */
    static List<DueMoment> moments(PlanDocument plan, PersonPlan person) {
        LocalDate first = joined(plan, person);
        var due = new ArrayList<DueMoment>();
        for (var moment : plan.moments()) {
            switch (moment) {
                case PlanDocument.AroundMilestone around -> {
                    LocalDate day = dateOf(plan, person, around.milestone())
                            .plusDays(around.days().longValueExact());
                    // The person's own later days can pass the end of the plan. The plan's own dates cannot.
                    LocalDate shared =
                            day.minusDays(person.milestone(around.milestone()).daysLater());
                    if (!day.isBefore(first) && !shared.isAfter(plan.endsOn())) {
                        due.add(new DueMoment(around.key(), around.key(), around.milestone(), at(plan, day, moment)));
                    }
                }
                case PlanDocument.Weekly weekly -> {
                    for (LocalDate day = first.with(TemporalAdjusters.nextOrSame(weekly.day()));
                            !day.isAfter(plan.endsOn());
                            day = day.plusWeeks(1)) {
                        due.add(new DueMoment(weekly.key() + "@" + day, weekly.key(), null, at(plan, day, moment)));
                    }
                }
            }
        }
        due.sort(Comparator.comparing(DueMoment::at).thenComparing(DueMoment::occasion));
        return List.copyOf(due);
    }

    /** The date of a milestone for this person, with their own later days. */
    public static LocalDate dateOf(PlanDocument plan, PersonPlan person, String key) {
        var milestone = plan.milestones().stream()
                .filter(candidate -> candidate.key().equals(key))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("The plan has no milestone " + key));
        LocalDate date = milestone.date() != null
                ? milestone.date()
                : joined(plan, person)
                        .plusDays(Objects.requireNonNull(milestone.daysAfterJoining())
                                .longValueExact());
        return date.plusDays(person.milestone(key).daysLater());
    }

    private static LocalDate joined(PlanDocument plan, PersonPlan person) {
        return person.joinedOn().isAfter(plan.startsOn()) ? person.joinedOn() : plan.startsOn();
    }

    private static Instant at(PlanDocument plan, LocalDate day, PlanDocument.Moment moment) {
        return day.atTime(moment.time()).atZone(plan.timeZone()).toInstant();
    }
}

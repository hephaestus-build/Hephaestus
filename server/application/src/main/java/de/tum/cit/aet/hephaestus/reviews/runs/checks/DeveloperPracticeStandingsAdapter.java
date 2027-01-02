package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.AssessmentPort.Standing;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.DeveloperPracticeStandings;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.PracticeStanding;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.PracticeStandingService.StandingSnapshot.PracticeStandingSnapshot;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.dto.PracticeStandingDTO;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Processing-qualified standings of one developer, using the Practice profile's selection and words. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class DeveloperPracticeStandingsAdapter implements DeveloperPracticeStandings {

    private final PracticeStandingService standings;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public List<Standing> standings(long workspaceId, long accountId) {
        int window = standings.standingWindow();
        return standings
                .getProcessingStandingSnapshots(workspaceId, accountId, List.of(clock.instant()))
                .getFirst()
                .practices()
                .values()
                .stream()
                .map(practice -> standing(practice, window))
                .toList();
    }

    private static Standing standing(PracticeStandingSnapshot practice, int window) {
        PracticeStandingDTO dto = practice.dto();
        return new Standing(
                dto.slug(),
                dto.name(),
                dto.groupName(),
                label(dto.standing()),
                isVerdict(dto.standing()),
                decidedWork(practice),
                dto.direction() == null ? null : dto.direction().name(),
                dto.toWorkOn().size(),
                dto.strengths().size(),
                practice.isHolding(window));
    }

    /**
     * How many pieces of work reached a verdict in the population the standing was read off: the live runs when one
     * judged the practice, else the requested and backfilled work.
     */
    static int decidedWork(PracticeStandingSnapshot practice) {
        int live = practice.trend().cleanWork().decidedWork();
        if (live > 0) {
            return live;
        }
        return (int) practice.evidence().stream()
                .filter(view -> view.check().outcome() == CheckOutcome.MET
                        || view.check().outcome() == CheckOutcome.NOT_MET)
                .map(view -> view.check().itemId())
                .distinct()
                .count();
    }

    private static boolean isVerdict(PracticeStanding standing) {
        return standing != PracticeStanding.NOT_OBSERVED && standing != PracticeStanding.NO_OPPORTUNITY;
    }

    /**
     * The Practice profile's words for a standing. Without one, the model learns no reason: a check that it may not
     * read does not count, so "not reviewed" could be false.
     */
    private static String label(PracticeStanding standing) {
        return switch (standing) {
            case DEVELOPING -> "Needs attention";
            case MIXED -> "Mixed feedback";
            case STRENGTH -> "Going well";
            case NO_OPPORTUNITY, NOT_OBSERVED -> "No standing yet";
        };
    }
}

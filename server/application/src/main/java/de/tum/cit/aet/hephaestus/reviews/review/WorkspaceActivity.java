package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.MentoringParticipants;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "overview", propagate = false)
public class WorkspaceActivity {
    private final WorkspaceActivityRepository runs;
    private final MentoringParticipants participants;
    private final AgentCapacityProperties capacity;

    @Transactional(readOnly = true)
    public boolean hasOverviewRuns(long workspaceId) {
        return runs.hasOverviewRuns(workspaceId);
    }

    @Transactional(readOnly = true)
    public MentoringActivityDTO mentoring(long workspaceId, Instant start, Instant end, boolean hourly) {
        String unit = hourly ? "hour" : "day";
        var days = runs.runDays(workspaceId, start, end, unit).stream()
                .map(row -> new MentoringActivityDTO.RunDay(
                        row.getDay(),
                        row.getOperation(),
                        row.getOutcome(),
                        row.getState(),
                        row.getAmount(),
                        row.getRetried(),
                        row.getWaiting(),
                        row.getElapsed(),
                        row.getCompletionSeconds()))
                .toList();
        long turns = days.stream()
                .filter(day -> day.operation().equals("TURN"))
                .mapToLong(MentoringActivityDTO.RunDay::amount)
                .sum();
        var tests = runs.practiceTests(workspaceId, start, end, unit);
        return new MentoringActivityDTO(
                runs.databaseClock(),
                turns,
                participants.activeMentoring(workspaceId),
                days,
                capacity.turns(),
                turns == 0 ? 0L : participants.knownParticipants(workspaceId, start, end),
                tests.stream()
                        .filter(row -> row.getDay() == null && row.getAmount() > 0)
                        .map(row -> new MentoringActivityDTO.Calibration(
                                row.getPractices(),
                                row.getVersions(),
                                row.getSavedCases(),
                                row.getComparisons(),
                                row.getQueued(),
                                row.getRunning(),
                                row.getComplete(),
                                row.getPartial(),
                                row.getFailed(),
                                row.getCancelled()))
                        .findFirst()
                        .orElse(null),
                tests.stream()
                        .filter(row -> row.getDay() != null)
                        .map(row -> new MentoringActivityDTO.TestDay(
                                row.getDay(),
                                row.getAmount(),
                                row.getQueued(),
                                row.getRunning(),
                                row.getComplete(),
                                row.getFailed(),
                                row.getCancelled(),
                                row.getPartial()))
                        .toList());
    }
}

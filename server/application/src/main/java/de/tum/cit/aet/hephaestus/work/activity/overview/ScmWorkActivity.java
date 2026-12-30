package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.work.scm.workspace.place.ScmPlaces;
import de.tum.cit.aet.hephaestus.work.spi.WorkActivityReader;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** The activity of repository work, from the ledger. An item is here only if the list of stored work holds it too. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ScmWorkActivity implements WorkActivityReader {
    private final ActivityService ledger;
    private final WorkItemRowRepository rows;
    private final ScmPlaces accounts;

    @Override
    public boolean covers(IntegrationKind tool) {
        return tool.family() == IntegrationFamily.SCM;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Found activity(long workspaceId, long accountId, Instant from, Instant to) {
        var days = ledger.days(workspaceId, new TimeRange(from, to));
        if (days.isEmpty()) return Found.NOTHING;
        var items = rows.located(
                workspaceId,
                accountId,
                days.stream().map(ActivityQueryRepository.Day::work).collect(Collectors.toSet()));
        var people = accounts.accounts(
                workspaceId,
                accountId,
                days.stream()
                        .collect(Collectors.groupingBy(
                                ActivityQueryRepository.Day::getConnectionId,
                                Collectors.mapping(ActivityQueryRepository.Day::getActorId, Collectors.toSet()))));
        return new Found(
                days.stream()
                        .filter(day ->
                                items.containsKey(new WorkItemRowRepository.Stored(day.getConnectionId(), day.work()))
                                        && people.getOrDefault(day.getConnectionId(), Map.of())
                                                .containsKey(day.getActorId()))
                        .map(day -> {
                            var item = Objects.requireNonNull(
                                    items.get(new WorkItemRowRepository.Stored(day.getConnectionId(), day.work())));
                            return new Event(
                                    item.ref(),
                                    item.origin(),
                                    Objects.requireNonNull(people.get(day.getConnectionId()))
                                            .get(day.getActorId()),
                                    ActivityKind.of(day.getEventType())
                                            .orElseThrow()
                                            .name(),
                                    day.getOccurredAt());
                        })
                        .toList(),
                Set.of());
    }
}

package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.evidence.ItemsErased;
import de.tum.cit.aet.hephaestus.context.evidence.PersonWorkErased;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExportSources;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.ChecksErased;
import de.tum.cit.aet.hephaestus.testconfig.IdempotentListenerIntegrationTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The work of two people of one workspace is erased. */
@Tag("integration")
class ErasureMarksIntegrationTest implements IdempotentListenerIntegrationTest<ErasureMarks, PersonWorkErased> {
    private static final Instant FIRST = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant SECOND = Instant.parse("2026-01-02T00:00:00Z");

    private record Mark(long workspace, Instant from, List<String> items) {}

    private record Withdrawn(long workspace, long account) {}

    private final Set<Mark> marks = new HashSet<>();
    private final Set<Withdrawn> withdrawn = new HashSet<>();
    private long subject;

    /** The workspace has one personal session, whose person has a ready export. */
    private ErasureMarks marks(long workspace) {
        var sessions = mock(SessionRecordRepository.class);
        when(sessions.findAddresses(anyLong())).thenReturn(List.of("personal:" + workspace + "/7"));
        when(sessions.findPeople(anyLong())).thenReturn(List.of(7L));
        doAnswer(call -> marks.add(new Mark(workspace, call.getArgument(2), List.of(call.<String[]>getArgument(4)))))
                .when(sessions)
                .markCopies(anyLong(), any(), any(), any(), any());
        var exports = mock(ExportSources.class);
        doAnswer(call -> withdrawn.add(new Withdrawn(workspace, call.getArgument(0))))
                .when(exports)
                .withdrawReady(anyLong());
        return new ErasureMarks(new CopyEnds(
                new RuntimeRequests("{}").runtime(),
                sessions,
                mock(OwnerScope.class),
                exports,
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                Clock.fixed(SECOND, ZoneOffset.UTC)));
    }

    private Object stateOf(long workspace) {
        var marked = new HashSet<List<Object>>();
        for (var mark : marks) if (mark.workspace() == workspace) marked.add(List.of(mark.from(), mark.items()));
        var people = new HashSet<Long>();
        for (var end : withdrawn) if (end.workspace() == workspace) people.add(end.account());
        return List.of(marked, people);
    }

    @Override
    public Events<PersonWorkErased> newEvents() {
        subject++;
        return new Events<>(
                new PersonWorkErased(UUID.randomUUID(), subject, FIRST, Set.of("4")),
                new PersonWorkErased(UUID.randomUUID(), subject, SECOND, Set.of("4")));
    }

    @Override
    public void deliver(PersonWorkErased event) {
        marks(event.workspaceId()).mark(event);
    }

    @Override
    public Object stateAfter(Events<PersonWorkErased> events) {
        return stateOf(events.first().workspaceId());
    }

    @Nested
    class Results implements IdempotentListenerIntegrationTest<ErasureMarks, ChecksErased> {
        @Override
        public Events<ChecksErased> newEvents() {
            subject++;
            return new Events<>(
                    new ChecksErased(UUID.randomUUID(), subject, Set.of(4L), FIRST),
                    new ChecksErased(UUID.randomUUID(), subject, Set.of(5L), SECOND));
        }

        @Override
        public void deliver(ChecksErased event) {
            marks(event.workspaceId()).mark(event);
        }

        @Override
        public Object stateAfter(Events<ChecksErased> events) {
            return stateOf(events.first().workspaceId());
        }
    }

    @Nested
    class Items implements IdempotentListenerIntegrationTest<ErasureMarks, ItemsErased> {
        @Override
        public Events<ItemsErased> newEvents() {
            subject++;
            return new Events<>(
                    new ItemsErased(UUID.randomUUID(), subject, Set.of(4L), FIRST, null),
                    new ItemsErased(UUID.randomUUID(), subject, Set.of(5L), SECOND, null));
        }

        @Override
        public void deliver(ItemsErased event) {
            marks(event.workspaceId()).mark(event);
        }

        @Override
        public Object stateAfter(Events<ItemsErased> events) {
            return stateOf(events.first().workspaceId());
        }
    }
}

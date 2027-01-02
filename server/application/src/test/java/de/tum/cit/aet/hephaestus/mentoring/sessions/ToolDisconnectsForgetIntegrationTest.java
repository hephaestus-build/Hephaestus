package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.evidence.ItemsErased;
import de.tum.cit.aet.hephaestus.context.evidence.PersonWorkErased;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionMessageRemoved;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionWords;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects.DeleteAgain;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects.ForgetLooks;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects.ForgetMessage;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects.ForgetTool;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExportSources;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.ChecksErased;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook;
import de.tum.cit.aet.hephaestus.testconfig.IdempotentListenerIntegrationTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A workspace connects a tool twice, and disconnects it twice. */
@Tag("integration")
class ToolDisconnectsForgetIntegrationTest implements IdempotentListenerIntegrationTest<ToolDisconnects, ForgetTool> {
    private final RuntimeRequests requests = new RuntimeRequests(
            "{\"ok\":true,\"value\":{\"position\":1,\"ended\":{\"notes\":0,\"turns\":0,\"messages\":1}}}");
    private final Set<Long> withoutExport = new HashSet<>();
    private long subject;

    private static ForgetTool event(long workspace, String at) {
        return new ForgetTool(UUID.randomUUID(), workspace, "T", Instant.parse(at));
    }

    @Override
    public Events<ForgetTool> newEvents() {
        subject++;
        return new Events<>(event(subject, "2026-01-01T00:00:00Z"), event(subject, "2026-01-02T00:00:00Z"));
    }

    /** The workspace has one personal session. */
    private ToolDisconnects disconnects(long workspace) {
        var sessions = mock(SessionRecordRepository.class);
        when(sessions.findPersonalSessions(anyLong())).thenReturn(List.of("personal:" + workspace + "/7"));
        when(sessions.findAddresses(anyLong())).thenReturn(List.of("personal:" + workspace + "/7"));
        new MarkedSessions(sessions);
        var owners = mock(OwnerScope.class);
        var exports = mock(ExportSources.class);
        doAnswer(call -> withoutExport.add(call.getArgument(0))).when(exports).changed(anyLong());
        var transactions = new TransactionTemplate(mock(PlatformTransactionManager.class));
        var clock = Clock.fixed(Instant.parse("2026-01-03T00:00:00Z"), ZoneOffset.UTC);
        return new ToolDisconnects(
                requests.runtime(),
                sessions,
                owners,
                exports,
                transactions,
                mock(ApplicationEventPublisher.class),
                clock,
                new CopyEnds(requests.runtime(), sessions, owners, exports, transactions, clock),
                mock(PersonalMessagePlaces.class),
                mock(SessionWords.class),
                mock(AnotherLook.class),
                mock(RecurringFeedbackTexts.class),
                mock(PersonalSessionAbsorption.class));
    }

    @Override
    public void deliver(ForgetTool event) {
        disconnects(event.workspaceId()).forget(event);
    }

    @Override
    public Object stateAfter(Events<ForgetTool> events) {
        return requests.takenBy("personal:" + events.first().workspaceId() + "/7");
    }

    /** Two messages without a known sender are deleted. */
    @Nested
    class Messages implements IdempotentListenerIntegrationTest<ToolDisconnects, ForgetMessage> {
        private ForgetMessage event(String message) {
            return new ForgetMessage(UUID.randomUUID(), subject, "T", "D7", message, Instant.EPOCH);
        }

        @Override
        public Events<ForgetMessage> newEvents() {
            subject++;
            return new Events<>(event("1767225600.000001"), event("1767225600.000002"));
        }

        @Override
        public void deliver(ForgetMessage event) {
            disconnects(event.workspaceId()).forget(event);
        }

        @Override
        public Object stateAfter(Events<ForgetMessage> events) {
            return requests.takenBy("personal:" + events.first().workspaceId() + "/7");
        }
    }

    /** Two people each lose a message from their personal session. */
    @Nested
    class Removals implements IdempotentListenerIntegrationTest<ToolDisconnects, SessionMessageRemoved> {
        private SessionMessageRemoved event(int person) {
            return new SessionMessageRemoved(
                    UUID.randomUUID(), subject, "personal:" + subject + "/" + (subject * 10 + person), "main", "m-1");
        }

        @Override
        public Events<SessionMessageRemoved> newEvents() {
            subject++;
            return new Events<>(event(1), event(2));
        }

        @Override
        public void deliver(SessionMessageRemoved event) {
            disconnects(event.workspaceId()).forget(event);
        }

        @Override
        public Object stateAfter(Events<SessionMessageRemoved> events) {
            long workspace = events.first().workspaceId();
            return List.of(withoutExport.contains(workspace * 10 + 1), withoutExport.contains(workspace * 10 + 2));
        }
    }

    /** A person deleted one message and then the whole conversation, and a restore repeats both. */
    @Nested
    class Deletions implements IdempotentListenerIntegrationTest<ToolDisconnects, DeleteAgain> {
        private DeleteAgain event(@Nullable String message) {
            return new DeleteAgain(
                    UUID.randomUUID(), subject, "personal:" + subject + "/7", "main", message, Instant.EPOCH);
        }

        @Override
        public Events<DeleteAgain> newEvents() {
            subject++;
            return new Events<>(event("m-1"), event(null));
        }

        @Override
        public void deliver(DeleteAgain event) {
            disconnects(event.workspaceId()).forget(event);
        }

        @Override
        public Object stateAfter(Events<DeleteAgain> events) {
            return requests.takenBy(events.first().personal());
        }
    }

    /** A workspace erases a channel, collects it again, and erases it again. */
    @Nested
    class Looks implements IdempotentListenerIntegrationTest<ToolDisconnects, ForgetLooks> {
        private ForgetLooks event(String at) {
            return new ForgetLooks(UUID.randomUUID(), subject, Instant.EPOCH, Instant.parse(at), null, Map.of());
        }

        @Override
        public Events<ForgetLooks> newEvents() {
            subject++;
            return new Events<>(event("2026-01-01T00:00:00Z"), event("2026-01-02T00:00:00Z"));
        }

        @Override
        public void deliver(ForgetLooks event) {
            disconnects(event.workspaceId()).forget(event);
        }

        @Override
        public Object stateAfter(Events<ForgetLooks> events) {
            return requests.takenBy("personal:" + events.first().workspaceId() + "/7");
        }
    }

    /** The results of one item are erased twice. */
    @Nested
    class Results implements IdempotentListenerIntegrationTest<ToolDisconnects, ChecksErased> {
        private ChecksErased event(String since) {
            return new ChecksErased(UUID.randomUUID(), subject, Set.of(4L), Instant.parse(since));
        }

        @Override
        public Events<ChecksErased> newEvents() {
            subject++;
            return new Events<>(event("2026-01-01T00:00:00Z"), event("2026-01-02T00:00:00Z"));
        }

        @Override
        public void deliver(ChecksErased event) {
            disconnects(event.workspaceId()).forget(event);
        }

        @Override
        public Object stateAfter(Events<ChecksErased> events) {
            return requests.takenBy("personal:" + events.first().workspaceId() + "/7");
        }
    }

    /** A document is deleted, and then its collection. */
    @Nested
    class Documents implements IdempotentListenerIntegrationTest<ToolDisconnects, ItemsErased> {
        private ItemsErased event(Set<Long> items) {
            return new ItemsErased(UUID.randomUUID(), subject, items, Instant.EPOCH, null);
        }

        @Override
        public Events<ItemsErased> newEvents() {
            subject++;
            return new Events<>(event(Set.of(4L)), event(Set.of(4L, 5L)));
        }

        @Override
        public void deliver(ItemsErased event) {
            disconnects(event.workspaceId()).forget(event);
        }

        @Override
        public Object stateAfter(Events<ItemsErased> events) {
            return requests.takenBy("personal:" + events.first().workspaceId() + "/7");
        }
    }

    /** The erasure of a person ends the copies of what they wrote, and later the erasure of another person does. */
    @Nested
    class Copies implements IdempotentListenerIntegrationTest<ToolDisconnects, PersonWorkErased> {
        private PersonWorkErased event(String since) {
            return new PersonWorkErased(UUID.randomUUID(), subject, Instant.parse(since), Set.of("4"));
        }

        @Override
        public Events<PersonWorkErased> newEvents() {
            subject++;
            return new Events<>(event("2026-01-01T00:00:00Z"), event("2026-01-02T00:00:00Z"));
        }

        @Override
        public void deliver(PersonWorkErased event) {
            disconnects(event.workspaceId()).forget(event);
        }

        @Override
        public Object stateAfter(Events<PersonWorkErased> events) {
            return requests.takenBy("personal:" + events.first().workspaceId() + "/7");
        }
    }
}

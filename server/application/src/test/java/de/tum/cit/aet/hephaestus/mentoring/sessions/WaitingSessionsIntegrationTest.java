package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionWaits.BudgetChanged;
import de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionWaits.Changed;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceResumedEvent;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.IdempotentListenerIntegrationTest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("integration")
class WaitingSessionsIntegrationTest {
    private final RuntimeRequests requests = new RuntimeRequests("{\"ok\":true,\"value\":{}}");
    private final SessionRecordRepository sessions = mock();
    private final OrganizationJobs organizations = mock();
    private final Workspaces workspaces = mock();
    private final WaitingSessions waiting = new WaitingSessions(
            sessions,
            requests.client,
            new TransactionTemplate(mock(PlatformTransactionManager.class)),
            mock(),
            organizations,
            workspaces);
    private final Map<Long, UUID> ids = new HashMap<>();
    private long next;

    private long prepare() {
        long workspace = ++next;
        var row = mock(SessionRecordRepository.Waiting.class);
        var id = UUID.randomUUID();
        ids.put(workspace, id);
        String address = "shared:" + workspace;
        when(row.getAddress()).thenReturn(address);
        when(row.getModelWait()).thenReturn(id);
        when(sessions.waiting(workspace)).thenReturn(List.of(row));
        doAnswer(call -> {
                    when(sessions.waiting(workspace)).thenReturn(List.of());
                    return null;
                })
                .when(sessions)
                .resumed(workspace, address, id);
        return workspace;
    }

    private List<Long> resumed(long first, long second) {
        verify(sessions).resumed(first, "shared:" + first, Objects.requireNonNull(ids.get(first)));
        verify(sessions).resumed(second, "shared:" + second, Objects.requireNonNull(ids.get(second)));
        var counts = List.of(requests.takenBy("shared:" + first), requests.takenBy("shared:" + second));
        assertThat(counts).containsExactly(1L, 1L);
        return counts;
    }

    @Nested
    class Settings implements IdempotentListenerIntegrationTest<WaitingSessions, Changed> {
        @Override
        public Events<Changed> newEvents() {
            return new Events<>(new Changed(prepare()), new Changed(prepare()));
        }

        @Override
        public void deliver(Changed event) {
            waiting.onChange(event);
        }

        @Override
        public Object stateAfter(Events<Changed> events) {
            return resumed(events.first().workspaceId(), events.second().workspaceId());
        }
    }

    @Nested
    class Resume implements IdempotentListenerIntegrationTest<WaitingSessions, WorkspaceResumedEvent> {
        @Override
        public Events<WorkspaceResumedEvent> newEvents() {
            return new Events<>(new WorkspaceResumedEvent(prepare()), new WorkspaceResumedEvent(prepare()));
        }

        @Override
        public void deliver(WorkspaceResumedEvent event) {
            waiting.onResume(event);
        }

        @Override
        public Object stateAfter(Events<WorkspaceResumedEvent> events) {
            return resumed(events.first().workspaceId(), events.second().workspaceId());
        }
    }

    @Nested
    class Budget implements IdempotentListenerIntegrationTest<WaitingSessions, BudgetChanged> {
        private WorkspaceFacts active() {
            long id = prepare();
            return new WorkspaceFacts(id, "work-" + id, "Work", false, WorkspaceFacts.State.ACTIVE);
        }

        @Override
        public Events<BudgetChanged> newEvents() {
            var active = List.of(active(), active());
            when(workspaces.active()).thenReturn(active);
            doAnswer(call -> {
                        call.<Runnable>getArgument(0).run();
                        return null;
                    })
                    .when(organizations)
                    .onInstallationChange(any());
            return new Events<>(new BudgetChanged(), new BudgetChanged());
        }

        @Override
        public void deliver(BudgetChanged event) {
            waiting.onBudget(event);
        }

        @Override
        public Object stateAfter(Events<BudgetChanged> events) {
            return resumed(next - 1, next);
        }
    }
}

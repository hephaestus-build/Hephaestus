package de.tum.cit.aet.hephaestus.mentor.agent.context.providers.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.integration.scm.context.ConversationContextQueryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.context.RecentAuthoredWorkContentSource;
import de.tum.cit.aet.hephaestus.integration.scm.context.ScmConversationWorkQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Access;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ConversationUserCounts;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ConversationWorkQuery;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSummaryFixtures;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.ObjectMapper;

class ConversationPersonalContextFreshnessTest extends BaseUnitTest {
    enum Source {
        USER,
        WORKSPACE,
        AUTHORED_WORK
    }

    @ParameterizedTest
    @EnumSource(Source.class)
    void shouldReadChangedProfileForTheNextTurnWithoutReusingFormattedPersonalContent(Source kind) throws Exception {
        var queries = mock(ConversationWorkQuery.class);
        var accounts = mock(AccountSummaryQuery.class);
        var mapper = new ObjectMapper();
        lenient().when(queries.reach(1L, 2L)).thenReturn(ConversationWorkQuery.Reach.READABLE);
        ContentSource source = switch (kind) {
            case USER -> {
                when(queries.fetchUserCounts(
                                eq(1L), eq(2L), any(Instant.class), any(Instant.class), any(Instant.class)))
                        .thenReturn(Optional.of(new ConversationUserCounts(0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L)));
                yield new UserContentSource(accounts, queries, mapper);
            }
            case WORKSPACE -> {
                var workspaces = mock(WorkspaceRepository.class);
                var workspace = new Workspace();
                workspace.setId(1L);
                workspace.setWorkspaceSlug("context-freshness");
                when(workspaces.findById(1L)).thenReturn(Optional.of(workspace));
                yield new WorkspaceContentSource(
                        accounts, WorkspaceSummaryFixtures.summaries(workspaces), queries, mapper);
            }
            case AUTHORED_WORK ->
                new RecentAuthoredWorkContentSource(
                        accounts,
                        mock(ConversationContextQueryRepository.class),
                        mock(ScmConversationWorkQuery.class),
                        mapper);
        };
        when(accounts.findAllByIds(List.of(2L)))
                .thenReturn(Map.of(2L, new AccountSummaryQuery.AccountSummary(2, "PROFILE-BEFORE-ERASURE", null)));
        var request = new ConversationContextRequest(
                1L, 2L, UUID.randomUUID(), null, Access.FULL, ConversationContextRequest.Sources.NONE);
        var first = new HashMap<String, byte[]>();
        source.contribute(request, first);
        assertThat(first).hasSize(1);
        var before = mapper.readTree(first.values().iterator().next());
        assertThat((kind == Source.AUTHORED_WORK
                                ? before.path("account").path("displayName")
                                : before.path("user").path("name"))
                        .asString())
                .isEqualTo("PROFILE-BEFORE-ERASURE");

        when(accounts.findAllByIds(List.of(2L)))
                .thenReturn(Map.of(2L, new AccountSummaryQuery.AccountSummary(2, "erased-2", null)));
        var second = new HashMap<String, byte[]>();
        source.contribute(request, second);
        assertThat(second).hasSize(1);
        var after = mapper.readTree(second.values().iterator().next());
        assertThat((kind == Source.AUTHORED_WORK
                                ? after.path("account").path("displayName")
                                : after.path("user").path("name"))
                        .asString())
                .isEqualTo("erased-2");
        assertThat(after.toString()).doesNotContain("PROFILE-BEFORE-ERASURE");
    }
}

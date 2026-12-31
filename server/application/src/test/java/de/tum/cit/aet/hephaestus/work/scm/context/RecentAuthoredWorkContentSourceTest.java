package de.tum.cit.aet.hephaestus.work.scm.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Access;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.RecentWork;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Work;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.Spy;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class RecentAuthoredWorkContentSourceTest extends BaseUnitTest {

    @Mock
    AccountSummaryQuery accounts;

    @Mock
    ToolOwnWork tool;

    @Mock
    ScmConversationWorkQuery work;

    @Spy
    ObjectMapper objectMapper = new ObjectMapper();

    RecentAuthoredWorkContentSource source;

    @BeforeEach
    void account() {
        when(tool.tools()).thenReturn(Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB));
        source = new RecentAuthoredWorkContentSource(accounts, new OwnWork(List.of(tool)), work, objectMapper);
        when(accounts.findAllByIds(List.of(2L)))
                .thenReturn(Map.of(2L, new AccountSummaryQuery.AccountSummary(2, "Student", null)));
    }

    @Test
    void shouldOmitBranchesAndCodeResourcesWhenOnlyTheMergeRequestIsReadable() {
        when(work.actors(1L, 2L))
                .thenReturn(List.of(new Reader(
                        5L,
                        IntegrationKind.GITLAB,
                        List.of(200L),
                        Map.of(new Source(7, 42), Set.of(Feature.CHANGES)))));
        when(tool.recentChanges(eq(1L), any(), anyInt()))
                .thenReturn(List.of(new RecentWork(work(50L, true, "Fix login", false), List.of(), null, null, null)));
        var row = source.buildPayload(1L, 2L).path("pullRequests").path(0);
        assertThat(row.path("title").asString()).isEqualTo("Fix login");
        for (String field : List.of("branch", "additions", "deletions", "resource", "reviewsResource"))
            assertThat(row.has(field)).as(field).isFalse();
    }

    @Test
    void shouldPublishMergedPullRequestResourcesUsingItsSourceId() {
        when(work.actors(1L, 2L)).thenReturn(List.of(new Reader(5L, IntegrationKind.GITHUB, List.of(200L), Map.of())));
        Work merged = work(4009553323L, true, "Add the simulator note", true);
        when(tool.recentChanges(eq(1L), any(), anyInt()))
                .thenReturn(List.of(new RecentWork(merged, List.of(), null, null, null)));
        when(tool.recentIssues(eq(1L), any(), anyInt()))
                .thenReturn(List.of(new RecentWork(
                        work(77L, false, "Follow up on the runtime check", false), List.of(), null, null, null)));

        JsonNode payload = source.buildPayload(1L, 2L);

        String resource = payload.get("pullRequests").get(0).get("resource").asString();
        assertThat(resource).isEqualTo("inputs/context/merge_readiness/4009553323.json");
        assertThat(MergeReadinessContentSource.pullRequestIdOf(resource)).contains(4009553323L);
        assertThat(payload.get("pullRequests").get(0).has("additions")).isFalse();
        assertThat(payload.get("pullRequests").get(0).has("deletions")).isFalse();
        when(tool.recentChanges(eq(1L), any(), anyInt()))
                .thenReturn(List.of(new RecentWork(merged, List.of(), 0, 0, null)));
        JsonNode read = source.buildPayload(1L, 2L).get("pullRequests").get(0);
        assertThat(read.get("additions").asInt()).isZero();
        assertThat(read.get("deletions").asInt()).isZero();
        String issueResource = payload.get("issues").get(0).get("resource").asString();
        assertThat(issueResource).isEqualTo("inputs/context/issue/77.json");
        assertThat(IssueDetailSource.issueIdOf(issueResource)).contains(77L);
        assertThat(payload.get("pullRequests").get(0).get("reviewsResource").asString())
                .isEqualTo("inputs/context/review_attempts/pull_request/4009553323.json");
        assertThat(payload.get("issues").get(0).get("reviewsResource").asString())
                .isEqualTo("inputs/context/review_attempts/issue/77.json");
        assertThat(payload.has("status")).isFalse();
        var sources = mock(ConversationContextRequest.Sources.class);
        source.contribute(
                new ConversationContextRequest(1L, 2L, UUID.randomUUID(), null, Access.FULL, sources), new HashMap<>());
        verify(sources).scmItem(4009553323L, RecentAuthoredWorkContentSource.OUTPUT_KEY);
        verify(sources).scmItem(77L, RecentAuthoredWorkContentSource.OUTPUT_KEY);
    }

    @Test
    void shouldSayTheListIsUnknownWhenTheAccountIsNotLinked() {
        when(work.actors(1L, 2L)).thenReturn(List.of(new Reader(5L, IntegrationKind.GITHUB, List.of(), Map.of())));

        JsonNode payload = source.buildPayload(1L, 2L);

        assertThat(payload.path("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(payload.path("reason").asString()).contains("no linked identity");
        assertThat(payload.has("pullRequests")).isFalse();
        assertThat(payload.has("issues")).isFalse();
        verify(tool, never()).recentChanges(anyLong(), any(), anyInt());
    }

    @Test
    void shouldSayTheListIsUnavailableWithoutAConnectedInstance() {
        when(work.actors(1L, 2L)).thenReturn(List.of());

        JsonNode payload = source.buildPayload(1L, 2L);

        assertThat(payload.path("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(payload.path("pullRequests")).isEmpty();
        assertThat(payload.path("issues")).isEmpty();
        verify(tool, never()).recentChanges(anyLong(), any(), anyInt());
    }

    private static Work work(long id, boolean change, String title, boolean codeReadable) {
        return new Work(
                id,
                change,
                9,
                title,
                null,
                42L,
                null,
                "OPEN",
                false,
                false,
                null,
                null,
                null,
                null,
                null,
                codeReadable);
    }
}

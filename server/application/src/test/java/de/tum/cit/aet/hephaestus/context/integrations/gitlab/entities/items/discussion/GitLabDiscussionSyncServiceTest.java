package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion;

import static de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.Vendor.GITLAB;
import static de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.assertVendorCouldReturn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.UnstoredNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabDiscussionWriter.Stored;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import reactor.core.publisher.Mono;

/** The page loop of the discussion sync, driven through scripted pages: what it reads, records and lets fail. */
class GitLabDiscussionSyncServiceTest extends BaseUnitTest {
    private static final long PROVIDER_ID = 2L;
    private static final long SCOPE_ID = 100L;
    private static final long ROW = 343218L;
    private static final long CONNECTION_ID = 1L;
    private static final String FULL_PATH = "hephaestustest/demo-repository";
    private static final String DOCUMENT = "GetMergeRequestDiscussions";
    private static final String HEAD = "b".repeat(40);

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);
    private final MergeRequestRepository mergeRequests = mock(MergeRequestRepository.class);
    private final GitLabDiscussionWriter writer = mock(GitLabDiscussionWriter.class);
    private final Deque<ClientGraphQlResponse> scriptedResponses = new ArrayDeque<>();
    private final MergeRequest mergeRequest = new MergeRequest();

    @Mock
    private HttpGraphQlClient client;

    @Mock
    private GraphQlClient.RequestSpec requestSpec;

    @Mock
    private GitLabGraphQlClientProvider graphQlClientProvider;

    private GitLabDiscussionSyncService service;

    @BeforeEach
    void setUp() {
        lenient()
                .when(graphQlClientProvider.forConnection(eq(SCOPE_ID), any(), any()))
                .thenReturn(client);
        lenient().when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);
        lenient().when(client.documentName(anyString())).thenReturn(requestSpec);
        lenient().when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
        lenient()
                .when(requestSpec.execute())
                .thenAnswer(
                        invocation -> scriptedResponses.isEmpty() ? Mono.empty() : Mono.just(scriptedResponses.poll()));
        when(mergeRequests.recordDiscussions(anyLong(), anyBoolean(), any(), any()))
                .thenReturn(1);
        when(writer.store(any(ReadDiscussion.class), anyLong(), anyLong(), anyLong(), any()))
                .thenReturn(new Stored(1, 0));
        service = new GitLabDiscussionSyncService(
                graphQlClientProvider,
                new GitLabGraphQlResponseHandler(new SimpleMeterRegistry()),
                writer,
                new GitLabSyncProperties(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ZERO),
                projectAdmission,
                mergeRequests);
        mergeRequest.setId(ROW);
        mergeRequest.setNativeId(343218L);
        mergeRequest.setIid(3);
        mergeRequest.setServerId(PROVIDER_ID);
    }

    @Test
    void shouldDiscardTheDiscussionsOfAReplacementAtTheSameNumber() {
        mergeRequest.setNativeId(343217L);
        scriptedResponses.add(discussionPage(List.of(discussion("a1", note("601"))), false));

        assertThat(sync()).isZero();

        verify(writer, never()).store(any(ReadDiscussion.class), anyLong(), anyLong(), anyLong(), any());
        assertNoStateRecorded();
    }

    @Test
    void shouldHandTheTypedConflictToTheMergeRequestSyncWithoutReadingTheNextPageWhenAWriteConflicts() {
        scriptedResponses.add(discussionPage(List.of(discussion("a1", note("601"))), true));
        scriptedResponses.add(discussionPage(List.of(discussion("a2", note("602"))), false));
        var conflict = new ObjectOptimisticLockingFailureException("private-repository-canary", "private-row-canary");
        when(writer.store(any(ReadDiscussion.class), anyLong(), anyLong(), anyLong(), any()))
                .thenThrow(conflict);

        assertThatThrownBy(this::sync).isSameAs(conflict);

        // GitLab is not blamed: the next page stays unread and nothing is recorded.
        assertThat(scriptedResponses).hasSize(1);
        assertNoStateRecorded();
    }

    @Test
    void shouldHandTheTypedConflictToTheMergeRequestSyncWhenRecordingTheResolutionsConflicts() {
        scriptedResponses.add(discussionPage(List.of(), false));
        var conflict = new ObjectOptimisticLockingFailureException("private-repository-canary", "private-row-canary");
        when(writer.recordResolutions(any(), anyInt(), anyLong(), any(), any())).thenThrow(conflict);

        assertThatThrownBy(this::sync).isSameAs(conflict);
    }

    /** Another failure loses one discussion. The others are stored, and the row says that notes are missing. */
    @Test
    void shouldReadEveryPageAndRecordTheMissingNotesWhenOneDiscussionFails() {
        scriptedResponses.add(discussionPage(List.of(discussion("a1", note("601"))), true));
        scriptedResponses.add(discussionPage(List.of(discussion("a2", note("602"))), false));
        when(writer.store(any(ReadDiscussion.class), anyLong(), anyLong(), anyLong(), any()))
                .thenThrow(new IllegalStateException("ordinary failure"))
                .thenReturn(new Stored(1, 0));

        assertThat(sync()).isOne();

        assertThat(scriptedResponses).isEmpty();
        assertRecorded(true, UnstoredNotes.REFUSED);
        assertThat(stateRecorded()).hasSize(2);
    }

    @Test
    void shouldHandOverTheHeadThatEachPageWasReadAt() {
        scriptedResponses.add(discussionPage(List.of(discussion("a1", note("601"))), true));
        scriptedResponses.add(discussionPage(List.of(discussion("a2", note("602"))), false, "c".repeat(40)));

        sync();

        var heads = ArgumentCaptor.forClass(String.class);
        verify(writer, times(2))
                .store(any(ReadDiscussion.class), eq(ROW), eq(SCOPE_ID), eq(CONNECTION_ID), heads.capture());
        assertThat(heads.getAllValues()).containsExactly(HEAD, "c".repeat(40));
    }

    @Test
    void shouldRecordTheDiscussionAsReadWholeWhenEveryPageAndNoteArrived() {
        scriptedResponses.add(discussionPage(List.of(discussion("a1", note("601"))), false));

        assertThat(sync()).isOne();

        assertRecorded(true, UnstoredNotes.NONE);
        assertThat(stateRecorded()).extracting(ReadDiscussion::nativeId).containsExactly("gid://gitlab/Discussion/a1");
    }

    @Test
    void shouldFinishTheReadAndRecordARefusedNote() {
        scriptedResponses.add(discussionPage(List.of(discussion("a1", note("601"))), false));
        when(writer.store(any(ReadDiscussion.class), anyLong(), anyLong(), anyLong(), any()))
                .thenReturn(new Stored(0, 1));

        assertThat(sync()).isZero();

        assertRecorded(true, UnstoredNotes.REFUSED);
    }

    @Test
    void shouldFinishTheReadAndRecordAnInternalNote() {
        var hidden = note("601");
        hidden.put("internal", true);
        scriptedResponses.add(discussionPage(List.of(discussion("a1", hidden)), false));

        sync();

        assertRecorded(true, UnstoredNotes.INTERNAL);
    }

    @Test
    void shouldRecordTheDiscussionAsNotReadWholeWhenAPageNeverArrives() {
        scriptedResponses.add(discussionPage(List.of(discussion("a1", note("601"))), true));

        sync();

        assertRecorded(false, null);
        assertNoStateRecorded();
    }

    @Test
    void shouldRecordTheDiscussionAsNotReadWholeWhenADiscussionHasMoreNotesThanOnePage() {
        scriptedResponses.add(
                discussionPage(List.of(discussion("a1", Map.of("hasNextPage", true), List.of(note("601")))), false));

        sync();

        assertRecorded(false, null);
    }

    @Test
    void shouldReadEveryPageOfALongDiscussion() {
        scriptedResponses.add(discussionPage(
                List.of(discussion("a1", Map.of("hasNextPage", true, "endCursor", "more"), List.of(note("601")))),
                false));
        scriptedResponses.add(GraphQlResponses.of(
                Map.of(
                        "note",
                        Map.of(
                                "discussion",
                                Map.of(
                                        "id",
                                        "gid://gitlab/Discussion/a1",
                                        "notes",
                                        Map.of(
                                                "pageInfo",
                                                Map.of("hasNextPage", false),
                                                "nodes",
                                                List.of(note("602")))))),
                List.of()));

        sync();

        verify(requestSpec).variable("note", "gid://gitlab/Note/601");
        verify(requestSpec).variable("after", "more");
        assertRecorded(true, UnstoredNotes.NONE);
        assertThat(stateRecorded().getFirst().notes())
                .extracting(ReadNote::nativeId)
                .containsExactly(601L, 602L);
    }

    private int sync() {
        var project = new Project();
        project.setId(7L);
        project.setNativeId(7L);
        project.setPathWithNamespace(FULL_PATH);
        project.setServerId(PROVIDER_ID);
        GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, project, 7L);
        return service.syncDiscussionsForMergeRequest(SCOPE_ID, project, mergeRequest);
    }

    private void assertRecorded(boolean whole, @Nullable UnstoredNotes unstored) {
        verify(mergeRequests).recordDiscussions(ROW, whole, unstored, null);
    }

    private void assertNoStateRecorded() {
        verify(writer, never()).recordResolutions(any(), anyInt(), anyLong(), any(), any());
    }

    private List<ReadDiscussion> stateRecorded() {
        ArgumentCaptor<List<ReadDiscussion>> read = ArgumentCaptor.captor();
        verify(writer).recordResolutions(any(), eq(3), eq(343218L), any(), read.capture());
        return read.getValue();
    }

    private static Map<String, Object> note(String id) {
        return new HashMap<>(Map.of(
                "id",
                "gid://gitlab/Note/" + id,
                "body",
                "Please add a regression test.",
                "system",
                false,
                "internal",
                false,
                "createdAt",
                "2026-04-15T10:23:58.766+02:00",
                "updatedAt",
                "2026-04-15T10:23:58.766+02:00",
                "author",
                Map.of("id", "gid://gitlab/User/90002", "username", "erika.maria.sample")));
    }

    private static Map<String, Object> discussion(String id, Map<String, Object> note) {
        return discussion(id, Map.of("hasNextPage", false), List.of(note));
    }

    private static Map<String, Object> discussion(
            String id, Map<String, Object> pageInfo, List<Map<String, Object>> notes) {
        return Map.of(
                "id",
                "gid://gitlab/Discussion/" + id,
                "resolved",
                false,
                "notes",
                Map.of("pageInfo", pageInfo, "nodes", notes));
    }

    /** One page of merge request !3's discussions. */
    private static ClientGraphQlResponse discussionPage(List<Map<String, Object>> nodes, boolean hasNextPage) {
        return discussionPage(nodes, hasNextPage, HEAD);
    }

    private static ClientGraphQlResponse discussionPage(
            List<Map<String, Object>> nodes, boolean hasNextPage, String head) {
        assertVendorCouldReturn(GITLAB, DOCUMENT, "project.mergeRequest.discussions.nodes", nodes);
        Map<String, @Nullable Object> pageInfo = new HashMap<>();
        pageInfo.put("hasNextPage", hasNextPage);
        pageInfo.put("endCursor", hasNextPage ? "next-page" : null);
        return GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "mergeRequest",
                                Map.of(
                                        "id",
                                        "gid://gitlab/MergeRequest/343218",
                                        "diffHeadSha",
                                        head,
                                        "discussions",
                                        Map.of("nodes", nodes, "pageInfo", pageInfo)))),
                List.of());
    }
}

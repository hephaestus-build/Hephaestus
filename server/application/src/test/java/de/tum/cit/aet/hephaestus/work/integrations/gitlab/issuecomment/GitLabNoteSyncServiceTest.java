package de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment;

import static de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.Vendor.GITLAB;
import static de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.assertVendorCouldReturn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.UnstoredNotes;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;

/** The page loop of the issue note sync, driven through GitLab's note pages and the page's write transaction. */
class GitLabNoteSyncServiceTest extends BaseUnitTest {
    private static final Long SCOPE_ID = 100L;
    private static final String FULL_PATH = "hephaestustest/demo-repository";
    private static final String DOCUMENT = "GetIssueNotes";

    private final IssueRepository issues = mock(IssueRepository.class);
    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);

    @Mock
    private GitLabGraphQlClientProvider graphQlClientProvider;

    @Mock
    private GitLabIssueCommentProcessor issueCommentProcessor;

    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private HttpGraphQlClient client;

    @Mock
    private GraphQlClient.RequestSpec requestSpec;

    private final Deque<ClientGraphQlResponse> scriptedResponses = new ArrayDeque<>();
    private GitLabNoteSyncService service;

    @BeforeEach
    void setUp() {
        lenient().when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        service = new GitLabNoteSyncService(
                graphQlClientProvider,
                new GitLabGraphQlResponseHandler(new SimpleMeterRegistry()),
                issueCommentProcessor,
                new GitLabSyncProperties(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ZERO),
                new TransactionTemplate(transactionManager),
                projectAdmission,
                issues);
        lenient().when(graphQlClientProvider.forScope(eq(SCOPE_ID), any())).thenReturn(client);
        lenient().when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);
        lenient().when(client.documentName(anyString())).thenReturn(requestSpec);
        lenient().when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
        lenient()
                .when(requestSpec.execute())
                .thenAnswer(
                        invocation -> scriptedResponses.isEmpty() ? Mono.empty() : Mono.just(scriptedResponses.poll()));
    }

    @Test
    void shouldHandTheTypedConflictToTheParentSyncWithoutReadingTheNextPageWhenANotePageWriteConflicts() {
        Repository repository = repository();
        scriptedResponses.add(page(true));
        scriptedResponses.add(page(false));
        var conflict = new ObjectOptimisticLockingFailureException("private-repository-canary", "private-row-canary");
        when(issueCommentProcessor.processFromSync(any(), any(), any(), any(), any(), eq(CommentRead.UNCONFIRMED)))
                .thenThrow(conflict);

        assertThatThrownBy(() -> service.syncNotesForIssue(SCOPE_ID, repository, 3, parent()))
                .isSameAs(conflict);
        assertThat(scriptedResponses).hasSize(1);
    }

    @Test
    void shouldKeepThePartialCountWhenANotePageFailsForAnotherReason() {
        Repository repository = repository();
        scriptedResponses.add(page(true));
        scriptedResponses.add(page(false));
        var failure = new IllegalStateException("ordinary failure");
        when(issueCommentProcessor.processFromSync(any(), any(), any(), any(), any(), eq(CommentRead.UNCONFIRMED)))
                .thenThrow(failure);

        assertThat(service.syncNotesForIssue(SCOPE_ID, repository, 3, parent())).isZero();
        assertThat(scriptedResponses).hasSize(1);
    }

    @Test
    void shouldKeepTheProviderTotalAndRememberAnInternalNoteOnTheLastPage() {
        var repository = repository();
        var issue = new Issue();
        issue.setId(8L);
        issue.setNativeId(88L);
        issue.setCommentsCount(2);
        scriptedResponses.add(page(true));
        var hidden = Map.of("id", "gid://gitlab/Note/502", "internal", true, "system", false);
        var last = Map.of("count", 2, "nodes", List.of(hidden), "pageInfo", Map.of("hasNextPage", false));
        scriptedResponses.add(GraphQlResponses.of(
                Map.of("project", Map.of("issue", Map.of("id", "gid://gitlab/Issue/88", "notes", last))), List.of()));
        when(issueCommentProcessor.processFromSync(any(), any(), any(), any(), any(), eq(CommentRead.UNCONFIRMED)))
                .thenReturn(new IssueComment());

        assertThat(service.syncNotesForIssue(SCOPE_ID, repository, 3, issue)).isOne();

        verify(issues).recordIssueDiscussion(SCOPE_ID, 8L, 2, 2, UnstoredNotes.INTERNAL, null);
        verify(issueCommentProcessor).processFromSync(any(), any(), any(), any(), any(), eq(CommentRead.UNCONFIRMED));
    }

    @Test
    void shouldRecordRefusalInsteadOfCertifyingTheVisibleNotes() {
        var issue = parent();
        scriptedResponses.add(page(true));
        scriptedResponses.add(page(false));
        when(issueCommentProcessor.processFromSync(any(), any(), any(), any(), any(), eq(CommentRead.UNCONFIRMED)))
                .thenReturn(new IssueComment())
                .thenReturn(null);

        assertThat(service.syncNotesForIssue(SCOPE_ID, repository(), 3, issue)).isOne();

        verify(issues, never())
                .recordIssueDiscussion(anyLong(), anyLong(), any(), anyInt(), eq(UnstoredNotes.NONE), any());
        verify(issues).recordIssueDiscussion(SCOPE_ID, 8L, 2, 2, UnstoredNotes.REFUSED, null);
    }

    /** A note that the writer withholds, as GitLab names an erased author, counts as handled: the read is whole. */
    @Test
    void shouldCountANoteThatTheWriterWithheldForAnErasedAuthorAsHandled() {
        var issue = parent();
        scriptedResponses.add(page(true));
        scriptedResponses.add(page(false));
        when(issueCommentProcessor.processFromSync(any(), any(), any(), any(), any(), eq(CommentRead.UNCONFIRMED)))
                .thenReturn(null);
        when(issueCommentProcessor.isErasedAuthor(any(), any())).thenReturn(true);

        service.syncNotesForIssue(SCOPE_ID, repository(), 3, issue);

        verify(issues).recordIssueDiscussion(SCOPE_ID, 8L, 2, 2, UnstoredNotes.NONE, null);
    }

    @Test
    void shouldNotRecordTheLastPageWhenTheCountExceedsTheNodes() {
        scriptedResponses.add(page(false));
        when(issueCommentProcessor.processFromSync(any(), any(), any(), any(), any(), eq(CommentRead.UNCONFIRMED)))
                .thenReturn(new IssueComment());

        assertThat(service.syncNotesForIssue(SCOPE_ID, repository(), 3, parent()))
                .isOne();

        verify(issues, never()).recordIssueDiscussion(anyLong(), anyLong(), any(), anyInt(), any(), any());
    }

    @Test
    void shouldNotRecordAMatchingCountWhenThePageLimitStopsTheRead() {
        var odd = notesPage(0, List.of(), "odd");
        var even = notesPage(0, List.of(), "even");
        for (int i = 0; i < GitLabSyncConstants.MAX_PAGINATION_PAGES; i++)
            scriptedResponses.add(i % 2 == 0 ? odd : even);

        service.syncNotesForIssue(SCOPE_ID, repository(), 3, parent());

        verify(requestSpec, times(GitLabSyncConstants.MAX_PAGINATION_PAGES)).execute();
        verify(issues, never()).recordIssueDiscussion(anyLong(), anyLong(), any(), anyInt(), any(), any());
    }

    @Test
    void shouldNotRecordAMatchingCountWhenTheLastPageFails() {
        scriptedResponses.add(notesPage(0, List.of(), "next"));
        scriptedResponses.add(GraphQlResponses.of(null, List.of(GraphQlResponses.error("Unavailable", "project"))));

        service.syncNotesForIssue(SCOPE_ID, repository(), 3, parent());

        verify(requestSpec, times(2)).execute();
        verify(issues, never()).recordIssueDiscussion(anyLong(), anyLong(), any(), anyInt(), any(), any());
    }

    @Test
    void shouldRememberAnInternalNoteWithoutClosingAStoppedRead() {
        var hidden = Map.of("id", "gid://gitlab/Note/502", "internal", true, "system", false);
        scriptedResponses.add(notesPage(1, List.of(hidden), "next"));

        service.syncNotesForIssue(SCOPE_ID, repository(), 3, parent());

        verify(issues).recordUnstoredNote(SCOPE_ID, 8L, UnstoredNotes.INTERNAL);
        verify(issues, never()).recordIssueDiscussion(anyLong(), anyLong(), any(), anyInt(), any(), any());
    }

    @Test
    void shouldDiscardANotePageOfAnotherIssueAtTheSameNumber() {
        var original = parent();
        original.setNativeId(89L);
        scriptedResponses.add(page(false));

        assertThat(service.syncNotesForIssue(SCOPE_ID, repository(), 3, original))
                .isZero();

        verify(issueCommentProcessor, never())
                .processFromSync(any(), any(), any(), any(), any(), eq(CommentRead.UNCONFIRMED));
        verify(issues, never()).recordIssueDiscussion(anyLong(), anyLong(), any(), anyInt(), any(), any());
    }

    private static Issue parent() {
        var issue = new Issue();
        issue.setId(8L);
        issue.setNativeId(88L);
        issue.setNumber(3);
        issue.setCommentsCount(2);
        var repository = new Repository();
        repository.setId(7L);
        issue.setRepository(repository);
        return issue;
    }

    private static ClientGraphQlResponse notesPage(int count, List<?> nodes, String cursor) {
        var page = Map.of("count", count, "nodes", nodes, "pageInfo", Map.of("hasNextPage", true, "endCursor", cursor));
        return GraphQlResponses.of(
                Map.of("project", Map.of("issue", Map.of("id", "gid://gitlab/Issue/88", "notes", page))), List.of());
    }

    private Repository repository() {
        IdentityProvider provider = new IdentityProvider();
        provider.setId(2L);
        Repository repository = new Repository();
        repository.setId(7L);
        repository.setNameWithOwner(FULL_PATH);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);
        return repository;
    }

    /** One page of issue #3's notes, holding one user comment. */
    private static ClientGraphQlResponse page(boolean hasNextPage) {
        List<Map<String, Object>> nodes = List.of(Map.of(
                "id",
                hasNextPage ? "gid://gitlab/Note/501" : "gid://gitlab/Note/502",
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
        assertVendorCouldReturn(GITLAB, DOCUMENT, "project.issue.notes.nodes", nodes);
        Map<String, @Nullable Object> pageInfo = new HashMap<>();
        pageInfo.put("hasNextPage", hasNextPage);
        pageInfo.put("endCursor", hasNextPage ? "next-page" : null);
        return GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "issue",
                                Map.of(
                                        "id",
                                        "gid://gitlab/Issue/88",
                                        "notes",
                                        Map.of("count", 2, "nodes", nodes, "pageInfo", pageInfo)))),
                List.of());
    }
}

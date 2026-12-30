package de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.actions.scm.feedback.ScmReviewFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.client.GitLabWebClients;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.GitLabIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.metrics.GitLabMetrics;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.AuthorAssociation;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItems;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.DeletedComments;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class GitLabNoteReconciliationIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private GitLabProjectAdmission projectAdmission;

    @Autowired
    private DeletedComments deletedComments;

    private final GitLabOrganizationLinkService links = mock(GitLabOrganizationLinkService.class);

    @Autowired
    private ObjectProvider<WebClient.Builder> webClients;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private SharedEventRecorder publications;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private IssueCommentRepository comments;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private PullRequestReviewCommentRepository diffComments;

    @Autowired
    private PullRequestReviewThreadRepository threads;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private DeletedItems deletedItems;

    @Autowired
    private GitLabIssueCommentProcessor noteWriter;

    private long workspaceId;
    private Repository repository;
    private Issue issue;
    private PullRequest mr;

    @BeforeEach
    void setUpNotes() {
        var provider = ensureGitLabProvider();
        repository = new Repository();
        repository.setNativeId(4001L);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("notes");
        repository.setNameWithOwner("team/notes");
        repository.setHtmlUrl("https://gitlab.com/team/notes");
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository = repositories.save(repository);
        var workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces, connections, WorkspaceTestFixtures.gitLabPatWorkspace("team"), provider.getServerUrl());
        workspaceId = Objects.requireNonNull(workspace.getId());
        var monitor = WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId());
        monitors.saveAndFlush(monitor);
        issue = new Issue();
        issue.setProviderId(Objects.requireNonNull(provider.getId()));
        issue.setNativeId(4002L);
        issue.setNumber(1);
        issue.setTitle("Issue");
        issue.setState(Issue.State.OPEN);
        issue.setRepository(repository);
        issue = issues.save(issue);
        mr = new PullRequest();
        mr.setProviderId(Objects.requireNonNull(provider.getId()));
        mr.setNativeId(4003L);
        mr.setNumber(1);
        mr.setTitle("MR");
        mr.setState(Issue.State.OPEN);
        mr.setRepository(repository);
        mr = pullRequests.save(mr);
    }

    @ParameterizedTest
    @ValueSource(strings = {"5001", "gid://gitlab/DiffNote/5001", "gid://gitlab/DiscussionNote/5001"})
    void shouldKeepTheMarkWhenTheMirrorWriteIsRefused(String ref, @Autowired ApplicationContext context) {
        var deleted = comment(issue, 5001);
        var shared = ScmReviewFixtures.deliveredToBoth(context, workspaceId, issue, ensureGitLabProvider(), ref);
        var service = service(request -> Mono.just(page("[]", 0, 1, "")));
        when(links.mayWriteRepository(workspaceId, repository)).thenReturn(true, false, true);

        assertThat(service.reconcileParent(workspaceId, repository, issue, null).removed())
                .isZero();
        assertThat(comments.findById(deleted.getId())).isPresent();
        shared.assertSeen("GONE");

        assertThat(service.reconcileParent(workspaceId, repository, issue, null).removed())
                .isOne();
        assertThat(comments.findById(deleted.getId())).isEmpty();
        shared.assertSeen("GONE");
    }

    @Test
    void shouldRemoveDeletedIssueNotesIncludingTheLastNoteWithoutTouchingAnotherParent(
            @Autowired ApplicationContext context) {
        var deleted = comment(issue, 5001);
        var other = comment(mr, 5002);
        var shared = ScmReviewFixtures.deliveredToBoth(
                context, workspaceId, issue, ensureGitLabProvider(), "gid://gitlab/Note/5001");
        var service = service(request -> Mono.just(page("[]", 0, 1, "")));
        assertThat(service.reconcileParent(workspaceId, repository, issue, null).removed())
                .isEqualTo(1);
        shared.assertSeen("GONE");
        assertThat(comments.findById(deleted.getId())).isEmpty();
        assertThat(comments.findById(other.getId())).isPresent();
        // The live-content query used by Hephaestus and evidence reads has no deleted body left to capture.
        assertThat(comments.findRecentByIssueIdWithAuthor(issue.getId(), PageRequest.of(0, 10)))
                .isEmpty();
    }

    @Test
    void shouldNotStoreADeletedNoteAgainWhenASyncReadItBeforeTheDeletion() {
        comment(issue, 5003);
        diffNote(thread(5004), 5005);
        var service = service(request -> Mono.just(page("[]", 0, 1, "")));
        assertThat(service.reconcileRepository(workspaceId, repository, null).removed())
                .isEqualTo(2);

        assertThat(noteWriter.processFromSync(
                        syncNote(5003), issue, repository.getProviderId(), workspaceId, null, CommentRead.UNCONFIRMED))
                .isNull();
        assertThat(noteWriter.processFromSync(
                        syncNote(5005), mr, repository.getProviderId(), workspaceId, null, CommentRead.UNCONFIRMED))
                .isNull();

        assertThat(comments.findNoteIdsByParentId(issue.getId(), Instant.now().plusSeconds(60)))
                .isEmpty();
        assertThat(comments.findNoteIdsByParentId(mr.getId(), Instant.now().plusSeconds(60)))
                .isEmpty();
        assertThat(noteWriter.processFromSync(
                        syncNote(5006), issue, repository.getProviderId(), workspaceId, null, CommentRead.UNCONFIRMED))
                .isNotNull();
    }

    private static GitLabIssueCommentProcessor.SyncNoteData syncNote(long id) {
        return new GitLabIssueCommentProcessor.SyncNoteData(
                id,
                "Words",
                "https://gitlab.com/note/" + id,
                null,
                null,
                null,
                null,
                null,
                null,
                "2026-01-31T18:27:14Z",
                "2026-01-31T18:27:14Z");
    }

    /** A GitLab replica that is behind neither lists the new note nor finds it. */
    @Test
    void shouldLeaveANewNoteForALaterPass() {
        var note = comment(issue, 5007);
        note.setCreatedAt(Instant.now());
        comments.save(note);
        var diffNote = diffNote(thread(5008), 5009);
        diffNote.setCreatedAt(Instant.now());
        diffComments.save(diffNote);
        var service = service(request -> Mono.just(page("[]", 0, 1, "")));

        assertThat(service.reconcileRepository(workspaceId, repository, null).removed())
                .isZero();

        assertThat(comments.findById(note.getId())).isPresent();
        assertThat(diffComments.findById(diffNote.getId())).isPresent();
    }

    @Test
    void shouldRemoveDeletedGeneralAndDiffMrNotesAndDetachASurvivingReply() {
        var general = comment(mr, 5100);
        var thread = thread(5101);
        var root = diffNote(thread, 5102);
        var bot = TestUserFactory.ensureUser(userRepository, "delivery-bot", 4567L, ensureGitLabProvider());
        bot.setType(User.Type.BOT);
        bot = userRepository.save(bot);
        general.setAuthor(bot);
        comments.save(general);
        root.setAuthor(bot);
        diffComments.save(root);
        var reply = diffNote(thread, 5103);
        reply.setInReplyTo(root);
        diffComments.save(reply);
        thread.setRootComment(root);
        threads.save(thread);
        var service = service(request -> Mono.just(page(
                "[{\"id\":5103,\"noteable_id\":4003,\"body\":\"Still"
                        + " here\",\"type\":\"DiffNote\",\"system\":false,\"author\":{\"id\":42}}]",
                1,
                1,
                "")));
        assertThat(service.reconcileParent(workspaceId, repository, mr, null).removed())
                .isEqualTo(2);
        assertThat(publications.inRepository(ScmDomainEvent.CommentDeleted.class, repository.getId()))
                .extracting(ScmDomainEvent.CommentDeleted::providerCommentId)
                .containsExactly("5100");
        assertThat(publications.inRepository(ScmDomainEvent.ReviewCommentDeleted.class, repository.getId()))
                .extracting(ScmDomainEvent.ReviewCommentDeleted::providerCommentId)
                .containsExactly("5102");
        assertThat(comments.findById(general.getId())).isEmpty();
        assertThat(diffComments.findById(root.getId())).isEmpty();
        assertThat(diffComments.findById(reply.getId()).orElseThrow().getInReplyTo())
                .isNull();
        assertThat(threads.findById(thread.getId()).orElseThrow().getRootComment())
                .isNull();
        assertThat(diffComments.findRecentWithContextByPullRequestId(mr.getId(), "GITLAB", PageRequest.of(0, 10)))
                .extracting(PullRequestReviewComment::getId)
                .containsExactly(reply.getId());
        assertThat(service(request -> Mono.just(page("[]", 0, 1, "")))
                        .reconcileParent(workspaceId, repository, mr, null)
                        .removed())
                .isEqualTo(1);
        assertThat(threads.findById(thread.getId())).isEmpty();
    }

    @Test
    void shouldDeleteNothingOnAnIncompleteListingAndStillReconcileTheNextParent() {
        var note = comment(issue, 5200);
        var other = comment(mr, 5201);
        AtomicInteger calls = new AtomicInteger();
        var service = service(request -> {
            if (request.url().getPath().contains("merge_requests")) return Mono.just(page("[]", 0, 1, ""));
            return calls.incrementAndGet() == 1
                    ? Mono.just(page("[{\"id\":5202,\"noteable_id\":4002}]", 2, 1, "2"))
                    : Mono.just(ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE)
                            .build());
        });
        var result = service.reconcileRepository(workspaceId, repository, null);
        assertThat(result.skipped()).isTrue();
        assertThat(result.removed()).isEqualTo(1);
        assertThat(comments.findById(note.getId())).isPresent();
        assertThat(comments.findById(other.getId())).isEmpty();
    }

    /**
     * A cancel before the first parent leaves parents unread: the pass is not complete, nothing is deleted, and the cancel
     * that stopped it is reported once.
     */
    @Test
    void shouldReportAnIncompletePassAndOneCancelWhenCancelledBeforeTheFirstParent() {
        var note = comment(issue, 5250);
        AtomicInteger calls = new AtomicInteger();
        var service = service(request -> {
            calls.incrementAndGet();
            return Mono.just(page("[]", 0, 1, ""));
        });
        var handle = mock(SyncExecutionHandle.class);
        doCallRealMethod().when(handle).stopsHere();
        when(handle.isCancellationRequested()).thenReturn(true);

        var result = service.reconcileRepository(workspaceId, repository, handle);

        assertThat(result.skipped()).isTrue();
        assertThat(result.removed()).isZero();
        assertThat(calls).hasValue(0);
        assertThat(comments.findById(note.getId())).isPresent();
        verify(handle).reportCancelled();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldReportEveryUnverifiedParentOfARepositoryInOneRecordWhenGitLabFailsEachRead(CapturedOutput output) {
        var issueNote = comment(issue, 5300);
        var mrNote = comment(mr, 5301);
        var service = service(request ->
                Mono.just(ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE).build()));

        var result = service.reconcileRepository(workspaceId, repository, null);

        assertThat(result.skipped()).isTrue();
        assertThat(result.unverified()).isEqualTo(2);
        assertThat(comments.findById(issueNote.getId())).isPresent();
        assertThat(comments.findById(mrNote.getId())).isPresent();
        String summary = "GitLab note reconciliation incomplete, notes that could not be verified stay:"
                + " workspaceId=" + workspaceId + ", repositoryId=" + repository.getId() + ", parentsUnverified=2";
        assertThat(output.getOut()).contains(summary);
        assertThat(output.getOut().split(Pattern.quote("GitLab note reconciliation incomplete"), -1))
                .hasSize(2);
    }

    @Test
    void shouldKeepNotesInsertedWhileListingAndRejectChangingCountsAndMissingPaginationProof() {
        var existing = comment(issue, 5300);
        AtomicInteger calls = new AtomicInteger();
        var service = service(request -> {
            if (calls.incrementAndGet() == 1) {
                comment(issue, 5301);
                return Mono.just(page("[{\"id\":5302,\"noteable_id\":4002}]", 2, 1, "2"));
            }
            return Mono.just(page("[{\"id\":5303,\"noteable_id\":4002}]", 3, 2, ""));
        });
        assertThat(service.reconcileParent(workspaceId, repository, issue, null).skipped())
                .isTrue();
        assertThat(comments.findById(existing.getId())).isPresent();
        var missingHeaders = service(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", "application/json")
                .body("[]")
                .build()));
        assertThat(missingHeaders
                        .reconcileParent(workspaceId, repository, issue, null)
                        .skipped())
                .isTrue();
        assertThat(comments.findById(existing.getId())).isPresent();
        assertThat(service(request -> {
                            comment(issue, 5304);
                            return Mono.just(page("[]", 0, 1, ""));
                        })
                        .reconcileParent(workspaceId, repository, issue, null)
                        .removed())
                .isEqualTo(2);
        assertThat(comments.findByNativeIdAndProviderId(5304L, repository.getProviderId()))
                .isPresent();
    }

    @Test
    void shouldKeepEveryCandidateWhenADirectCheckFindsAMissedNoteOrFails() {
        var missing = comment(issue, 5400);
        var stillPresent = comment(issue, 5401);
        var complete = (ExchangeFunction) request -> Mono.just(page("[]", 0, 1, ""));
        var service = service(
                complete,
                request -> Mono.just(ClientResponse.create(
                                request.url().getPath().endsWith("/5401") ? HttpStatus.OK : HttpStatus.NOT_FOUND)
                        .build()));
        assertThat(service.reconcileParent(workspaceId, repository, issue, null).skipped())
                .isTrue();
        assertThat(comments.findById(missing.getId())).isPresent();
        assertThat(comments.findById(stillPresent.getId())).isPresent();
        // Nothing was deleted, so nothing is remembered as deleted.
        assertThat(noteWriter.processFromSync(
                        syncNote(5400), issue, repository.getProviderId(), workspaceId, null, CommentRead.UNCONFIRMED))
                .isNotNull();
        assertThat(service(
                                complete,
                                request -> Mono.just(ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE)
                                        .build()))
                        .reconcileParent(workspaceId, repository, issue, null)
                        .skipped())
                .isTrue();
        assertThat(comments.findById(missing.getId())).isPresent();
        assertThat(comments.findById(stillPresent.getId())).isPresent();
    }

    /** GitLab replicas can lag: the list names the new item while the parent reads still return the original. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepEveryNoteAndThreadWhenTheListingNamesAnotherParent(boolean mergeRequest) {
        var stored = storedNotes(mergeRequest);
        var service = service(request -> Mono.just(page("[{\"id\":9101,\"noteable_id\":9100}]", 1, 1, "")));

        var result = service.reconcileParent(workspaceId, repository, stored.parent(), null);

        assertThat(result).isEqualTo(new GitLabNoteReconciliationService.Outcome(0, true, 1));
        assertUntouched(stored);
        assertRefusedOnceAt(mergeRequest ? "merge_request_note_sweep" : "issue_note_sweep");
    }

    /** GitLab gave the number to another item without notes: the empty list and each 404 are not about the original. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepEveryNoteAndThreadWhenAnotherItemHoldsTheNumber(boolean mergeRequest) {
        var stored = storedNotes(mergeRequest);
        var noteReads = new AtomicInteger();
        var service = service(
                request -> Mono.just(page("[]", 0, 1, "")),
                request -> {
                    noteReads.incrementAndGet();
                    return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
                },
                request -> Mono.just(parent("{\"id\":9100}")));

        var result = service.reconcileParent(workspaceId, repository, stored.parent(), null);

        assertThat(result).isEqualTo(new GitLabNoteReconciliationService.Outcome(0, true, 1));
        assertUntouched(stored);
        assertThat(noteReads)
                .as("no request for each note of a replaced parent")
                .hasValue(0);
        assertRefusedOnceAt(mergeRequest ? "merge_request_note_sweep" : "issue_note_sweep");
    }

    /** The number changes hands before the last direct note read, so only that 404 is about the new item. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepEveryNoteAndThreadWhenTheNumberChangesHandsDuringConfirmation(boolean mergeRequest) {
        var stored = storedNotes(mergeRequest);
        List<String> missing = mergeRequest ? List.of("5500", "5501", "5503", "5504") : List.of("5500", "5501");
        var read = new ArrayList<String>();
        var service = service(
                request -> Mono.just(page("[]", 0, 1, "")),
                request -> {
                    String path = request.url().getPath();
                    read.add(path.substring(path.lastIndexOf('/') + 1));
                    return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
                },
                request -> Mono.just(parent("{\"id\":"
                        + (read.size() == missing.size()
                                ? 9100
                                : stored.parent().getNativeId())
                        + "}")));

        var result = service.reconcileParent(workspaceId, repository, stored.parent(), null);

        assertThat(read).containsExactlyInAnyOrderElementsOf(missing);
        assertThat(result).isEqualTo(new GitLabNoteReconciliationService.Outcome(0, true, 1));
        assertUntouched(stored);
        assertRefusedOnceAt(mergeRequest ? "merge_request_note_sweep" : "issue_note_sweep");
    }

    @ParameterizedTest
    @MethodSource("unverifiableParents")
    void shouldKeepEveryNoteAndThreadWhenTheParentCannotBeVerified(
            boolean mergeRequest, HttpStatus status, String body) {
        var stored = storedNotes(mergeRequest);
        var service = service(
                request -> Mono.just(page("[]", 0, 1, "")),
                request -> Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build()),
                request -> Mono.just(ClientResponse.create(status)
                        .header("Content-Type", "application/json")
                        .body(body)
                        .build()));

        var result = service.reconcileParent(workspaceId, repository, stored.parent(), null);

        assertThat(result).isEqualTo(new GitLabNoteReconciliationService.Outcome(0, true, 1));
        assertUntouched(stored);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepEveryNoteAndThreadWhenOnlyTheLastParentReadFails(boolean mergeRequest) {
        var stored = storedNotes(mergeRequest);
        var parentReads = new AtomicInteger();
        var service = service(
                request -> Mono.just(page("[]", 0, 1, "")),
                request -> Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build()),
                request -> Mono.just(
                        parentReads.incrementAndGet() == 1
                                ? parent("{\"id\":" + stored.parent().getNativeId() + "}")
                                : ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE)
                                        .build()));

        var result = service.reconcileParent(workspaceId, repository, stored.parent(), null);

        // The first read of the parent answers. The client makes three attempts for the last one, because GitLab has an
        // outage.
        assertThat(parentReads).hasValue(1 + 3);
        assertThat(result).isEqualTo(new GitLabNoteReconciliationService.Outcome(0, true, 1));
        assertUntouched(stored);
    }

    static Stream<Arguments> unverifiableParents() {
        return Stream.of(false, true)
                .flatMap(mergeRequest -> Stream.of(
                        Arguments.of(mergeRequest, HttpStatus.NOT_FOUND, "{\"message\":\"404 Not found\"}"),
                        Arguments.of(mergeRequest, HttpStatus.SERVICE_UNAVAILABLE, "{}"),
                        Arguments.of(mergeRequest, HttpStatus.OK, "{}"),
                        Arguments.of(mergeRequest, HttpStatus.OK, "")));
    }

    @Test
    void shouldRemoveAnEmptyThreadOnlyWhileTheStoredMergeRequestHoldsTheNumber() {
        var empty = thread(5601);
        var listing = (ExchangeFunction) request -> Mono.just(page("[]", 0, 1, ""));
        var confirmation = (ExchangeFunction)
                request -> Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());

        var replaced = service(listing, confirmation, request -> Mono.just(parent("{\"id\":9100}")))
                .reconcileParent(workspaceId, repository, mr, null);

        assertThat(replaced.skipped()).isTrue();
        assertThat(threads.findById(empty.getId())).isPresent();

        var unchanged = service(listing).reconcileParent(workspaceId, repository, mr, null);

        assertThat(unchanged.skipped()).isFalse();
        assertThat(threads.findById(empty.getId())).isEmpty();
    }

    @Test
    void shouldNotReadTheParentWhenGitLabStillListsEveryStoredNote() {
        diffNote(thread(5701), 5702);
        var parentReads = new AtomicInteger();
        var service = service(
                request -> Mono.just(page("[{\"id\":5702,\"noteable_id\":4003}]", 1, 1, "")),
                request -> Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build()),
                request -> {
                    parentReads.incrementAndGet();
                    return Mono.just(parent("{\"id\":4003}"));
                });

        var result = service.reconcileParent(workspaceId, repository, mr, null);

        assertThat(result).isEqualTo(new GitLabNoteReconciliationService.Outcome(0, false, 0));
        assertThat(parentReads).hasValue(0);
    }

    /**
     * GitLab accepts a description of a million characters, above the default response limit of the client. It runs
     * over HTTP, because a stubbed response decodes with its own limit and not with the client's.
     */
    @Test
    void shouldRemoveADeletedNoteOfAnIssueWithALongDescription() throws IOException {
        var deleted = comment(issue, 5801);
        try (var gitLab = new MockWebServer()) {
            gitLab.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    var response = new MockResponse.Builder().addHeader("Content-Type", "application/json");
                    return switch (request.getUrl().encodedPath()) {
                        case "/api/v4/projects/4001/issues/1/notes" ->
                            response.addHeader("X-Total", "0")
                                    .addHeader("X-Page", "1")
                                    .addHeader("X-Next-Page", "")
                                    .body("[]")
                                    .build();
                        case "/api/v4/projects/4001/issues/1" ->
                            response.body("{\"id\":4002,\"description\":\"" + "a".repeat(1_000_000) + "\"}")
                                    .build();
                        case "/api/v4/projects/4001/issues/1/notes/5801" ->
                            response.code(404).build();
                        default -> response.code(500).build();
                    };
                }
            });
            gitLab.start();
            var service = service(gitLab.url("/").toString().replaceAll("/$", ""), () -> webClients.getObject());

            assertThat(service.reconcileParent(workspaceId, repository, issue, null)
                            .removed())
                    .isEqualTo(1);
        }
        assertThat(comments.findById(deleted.getId())).isEmpty();
    }

    /** Two comments and, on a merge request, a thread with a root and its reply. */
    private record StoredNotes(
            Issue parent,
            List<IssueComment> comments,
            @Nullable PullRequestReviewThread thread,
            @Nullable PullRequestReviewComment root,
            @Nullable PullRequestReviewComment reply) {}

    private StoredNotes storedNotes(boolean mergeRequest) {
        Issue parent = mergeRequest ? mr : issue;
        var general = List.of(comment(parent, 5500), comment(parent, 5501));
        if (!mergeRequest) return new StoredNotes(parent, general, null, null, null);
        var thread = thread(5502);
        var root = diffNote(thread, 5503);
        var reply = diffNote(thread, 5504);
        reply.setInReplyTo(root);
        diffComments.save(reply);
        thread.setRootComment(root);
        threads.save(thread);
        return new StoredNotes(parent, general, thread, root, reply);
    }

    private void assertRefusedOnceAt(String path) {
        assertThat(meters.find(GitLabMetrics.SCM_ITEM_IDENTITY_REFUSALS).counters())
                .filteredOn(counter -> counter.count() > 0)
                .singleElement()
                .satisfies(counter -> {
                    assertThat(counter.getId().getTag("path")).isEqualTo(path);
                    assertThat(counter.count()).isOne();
                });
    }

    private void assertUntouched(StoredNotes stored) {
        for (var comment : stored.comments())
            assertThat(comments.findById(comment.getId())).isPresent();
        var thread = stored.thread();
        var root = stored.root();
        var reply = stored.reply();
        if (thread == null || root == null || reply == null) return;
        // The links are lazy, so they are read in a transaction.
        transactions.executeWithoutResult(status -> {
            assertThat(diffComments.findById(reply.getId()).orElseThrow().getInReplyTo())
                    .isEqualTo(diffComments.findById(root.getId()).orElseThrow());
            assertThat(threads.findById(thread.getId()).orElseThrow().getRootComment())
                    .isEqualTo(diffComments.findById(root.getId()).orElseThrow());
        });
    }

    private GitLabNoteReconciliationService service(ExchangeFunction exchange) {
        return service(
                exchange,
                request -> Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build()));
    }

    /** The number still holds the stored parent. */
    private GitLabNoteReconciliationService service(ExchangeFunction exchange, ExchangeFunction confirmation) {
        return service(
                exchange,
                confirmation,
                request -> Mono.just(parent(
                        request.url().getPath().contains("/merge_requests/") ? "{\"id\":4003}" : "{\"id\":4002}")));
    }

    private GitLabNoteReconciliationService service(
            ExchangeFunction exchange, ExchangeFunction confirmation, ExchangeFunction parent) {
        return service(
                "https://gitlab.com",
                () -> WebClient.builder().exchangeFunction(request -> {
                    assertThat(request.url().getRawPath()).startsWith("/api/v4/projects/4001/");
                    if (request.url().getPath().matches(".*/(issues|merge_requests)/1"))
                        return parent.exchange(request);
                    return request.url().getPath().matches(".*/notes/[0-9]+")
                            ? confirmation.exchange(request)
                            : exchange.exchange(request);
                }));
    }

    private GitLabNoteReconciliationService service(String serverUrl, GitLabWebClients clients) {
        var credentials = new ConnectedWorkspaces();
        var grant = projectAdmission
                .capture(workspaceId, repository)
                .orElseThrow()
                .connection()
                .fencingToken();
        var source = ActiveConnectionFixtures.gitLab(grant.connectionId(), 41L, serverUrl);
        credentials.connect(workspaceId, ActiveConnectionFixtures.withGrant(source, grant), "stored-token");
        var gitlab = GitLabCallsFixture.over(credentials, clients);
        when(links.mayWriteRepository(workspaceId, repository)).thenReturn(true);
        var properties = new GitLabSyncProperties(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ZERO);
        return new GitLabNoteReconciliationService(
                issues,
                comments,
                diffComments,
                threads,
                new GitLabNoteClient(gitlab, properties, new GitLabItemIdentity(meters)),
                transactions,
                links,
                events,
                Clock.systemUTC(),
                projectAdmission,
                deletedItems,
                deletedComments);
    }

    private static ClientResponse parent(String body) {
        return ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", "application/json")
                .body(body)
                .build();
    }

    private static ClientResponse page(String body, int total, int page, String next) {
        return ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", "application/json")
                .header("X-Total", String.valueOf(total))
                .header("X-Page", String.valueOf(page))
                .header("X-Next-Page", next)
                .body(body)
                .build();
    }

    private IssueComment comment(Issue parent, long id) {
        var comment = new IssueComment();
        comment.setProviderId(repository.getProviderId());
        comment.setNativeId(id);
        comment.setIssue(parent);
        comment.setBody("Note " + id);
        comment.setHtmlUrl("https://gitlab.com/note/" + id);
        comment.setAuthorAssociation(AuthorAssociation.NONE);
        comment.setCreatedAt(Instant.now().minus(Duration.ofHours(1)));
        return comments.save(comment);
    }

    private PullRequestReviewThread thread(long id) {
        var thread = new PullRequestReviewThread();
        thread.setProviderId(repository.getProviderId());
        thread.setNativeId(id);
        thread.setNodeId("discussion-" + id);
        thread.setPath("file.java");
        thread.setPullRequest(mr);
        return threads.save(thread);
    }

    private PullRequestReviewComment diffNote(PullRequestReviewThread thread, long id) {
        var comment = new PullRequestReviewComment();
        comment.setProviderId(repository.getProviderId());
        comment.setNativeId(id);
        comment.setBody("Diff note " + id);
        comment.setPath("file.java");
        comment.setHtmlUrl("https://gitlab.com/note/" + id);
        comment.setPullRequest(mr);
        comment.setThread(thread);
        comment.setCreatedAt(Instant.now().minus(Duration.ofHours(1)));
        return diffComments.save(comment);
    }
}

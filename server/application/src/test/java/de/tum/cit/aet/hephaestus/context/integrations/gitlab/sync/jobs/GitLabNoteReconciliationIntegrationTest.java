package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmReviewFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.DeletedComments;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebClients;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabTablesIntegrationTest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWork;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.Discussion;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabNoteProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabNoteRemoval;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.Note;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.NoteRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.metrics.GitLabMetrics;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectWriteAccess;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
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
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class GitLabNoteReconciliationIntegrationTest extends GitLabTablesIntegrationTest {
    @Autowired
    private GitLabProjectAdmission projectAdmission;

    @Autowired
    private DeletedComments deletedComments;

    private final GitLabProjectWriteAccess access = mock(GitLabProjectWriteAccess.class);

    @Autowired
    private ObjectProvider<WebClient.Builder> webClients;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @Autowired
    private SharedEventRecorder publications;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private GitLabNoteRemoval removal;

    @Autowired
    private GitLabNoteProcessor noteWriter;

    /** The rows of an earlier test stay, so each test gives its notes ids of its own. */
    private final long firstNote = ThreadLocalRandom.current().nextLong(1, 1L << 40) * 10_000;

    private GitLabIssue issue;
    private MergeRequest mr;

    @BeforeEach
    void setUpNotes() {
        issue = issue(1, 0);
        mr = mergeRequest(1, null);
    }

    @Test
    void eachWorkspaceConfirmsItsOwnDeletedMergeRequestReceipt(@Autowired ApplicationContext context) {
        var deleted = comment(mr, 5001);
        var shared = delivered(
                context,
                new ScmReviewFixtures.Work(
                        mr.getId(),
                        project.getId(),
                        author,
                        Objects.requireNonNull(mr.getTitle()),
                        mr.getDescription()));
        ExchangeFunction remaining = request -> Mono.just(page(listed(mr, 5003), 1, 1, ""));
        ExchangeFunction missing =
                request -> Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
        ExchangeFunction present = request -> Mono.just(parent("{\"id\":" + mr.getNativeId() + "}"));
        assertThat(service(remaining).reconcileParent(mr).removed()).isOne();
        assertThat(notes.findById(deleted.getId())).isEmpty();
        shared.assertTakenBack(true, false);

        long second = shared.second();
        ExchangeFunction incomplete = request -> Mono.just(page("[]", 1, 1, ""));
        assertThat(reconciledIn(second, incomplete, missing, present).skipped()).isTrue();
        shared.assertTakenBack(true, false);
        assertThat(reconciledIn(second, remaining, missing, missing).skipped()).isTrue();
        shared.assertTakenBack(true, false);
        assertThat(reconciledIn(second, remaining, missing, present).removed()).isZero();
        shared.assertTakenBack(true, true);
    }

    @Test
    void shouldKeepTheMarkWhenTheMirrorWriteIsRefused(@Autowired ApplicationContext context) {
        var deleted = comment(issue, 5001);
        var shared = delivered(context);
        var service = service(request -> Mono.just(page("[]", 0, 1, "")));
        when(access.mayWrite(workspaceId, project)).thenReturn(true, false, true);

        assertThat(service.reconcileParent(issue).removed()).isZero();
        assertThat(notes.findById(deleted.getId())).isPresent();
        shared.assertTakenBack(true, false);

        assertThat(service.reconcileParent(issue).removed()).isOne();
        assertThat(notes.findById(deleted.getId())).isEmpty();
        shared.assertTakenBack(true, false);
    }

    @Test
    void shouldRemoveDeletedIssueNotesIncludingTheLastNoteWithoutTouchingAnotherParent(
            @Autowired ApplicationContext context) {
        var deleted = comment(issue, 5001);
        var other = comment(mr, 5002);
        var shared = delivered(context);
        var service = service(request -> Mono.just(page("[]", 0, 1, "")));
        assertThat(service.reconcileParent(issue).removed()).isEqualTo(1);
        shared.assertTakenBack(true, false);
        assertThat(notes.findById(deleted.getId())).isEmpty();
        assertThat(notes.findById(other.getId())).isPresent();
        // The live-content query used by Hephaestus and evidence reads has no deleted body left to capture.
        assertThat(notes.findOnWork(issue.getId())).isEmpty();
    }

    @Test
    void shouldNotStoreADeletedNoteAgainWhenASyncReadItBeforeTheDeletion() {
        comment(issue, 1);
        diffNote(discussion(mr), 2);
        var service = service(request -> Mono.just(page("[]", 0, 1, "")));
        assertThat(service.reconcileRepository(null).removed()).isEqualTo(2);

        assertThat(syncNote(issue, 1).outcome()).isEqualTo(GitLabNoteProcessor.Outcome.DELETED);
        assertThat(syncNote(mr, 2).outcome()).isEqualTo(GitLabNoteProcessor.Outcome.DELETED);

        assertThat(notes.findListed(issue.getId(), Instant.now().plusSeconds(60)))
                .isEmpty();
        assertThat(notes.findListed(mr.getId(), Instant.now().plusSeconds(60))).isEmpty();
        assertThat(syncNote(issue, 3).outcome()).isEqualTo(GitLabNoteProcessor.Outcome.STORED);
    }

    private GitLabNoteProcessor.Result syncNote(GitLabWork parent, int number) {
        var at = Instant.parse("2026-01-31T18:27:14Z");
        var data = new GitLabNoteProcessor.NoteData(
                note(number), "Words", "https://gitlab.com/note/" + number, null, at, at, null, null);
        var context = EventContext.forSync(workspaceId, project.ref(), IdentityProviderType.GITLAB, Instant.now());
        return Objects.requireNonNull(transactions.execute(
                status -> noteWriter.storeRead(data, parent, null, context, CommentRead.UNCONFIRMED)));
    }

    /** A GitLab replica that is behind neither lists the new note nor finds it. */
    @Test
    void shouldLeaveANewNoteForALaterPass() {
        var note = comment(issue, 5007);
        note.setCreatedAt(Instant.now());
        notes.saveAndFlush(note);
        var diffNote = diffNote(discussion(mr), 9);
        diffNote.setCreatedAt(Instant.now());
        notes.saveAndFlush(diffNote);
        var service = service(request -> Mono.just(page("[]", 0, 1, "")));

        assertThat(service.reconcileRepository(null).removed()).isZero();

        assertThat(notes.findById(note.getId())).isPresent();
        assertThat(notes.findById(diffNote.getId())).isPresent();
    }

    @Test
    void shouldRemoveDeletedNotesOfAMergeRequestAndKeepTheDiscussionUntilItsLastReplyGoes() {
        var general = comment(mr, 1);
        var discussion = discussion(mr);
        var first = diffNote(discussion, 2);
        var reply = diffNote(discussion, 3);
        var service = service(request -> Mono.just(page(
                "[{\"id\":" + note(3) + ",\"noteable_id\":" + mr.getNativeId()
                        + ",\"body\":\"Still here\",\"type\":\"DiffNote\",\"system\":false,\"author\":{\"id\":42}}]",
                1,
                1,
                "")));
        assertThat(service.reconcileParent(mr).removed()).isEqualTo(2);
        assertThat(publications.inRepository(ScmDomainEvent.CommentDeleted.class, project.getId()))
                .extracting(ScmDomainEvent.CommentDeleted::providerCommentId)
                .containsExactly(Long.toString(note(1)));
        assertThat(publications.inRepository(ScmDomainEvent.ReviewCommentDeleted.class, project.getId()))
                .extracting(ScmDomainEvent.ReviewCommentDeleted::providerCommentId)
                .containsExactly(Long.toString(note(2)));
        assertThat(notes.findById(general.getId())).isEmpty();
        assertThat(notes.findById(first.getId())).isEmpty();
        assertThat(notes.findListed(mr.getId(), Instant.now()))
                .extracting(NoteRepository.Listed::getId)
                .containsExactly(reply.getId());
        assertThat(discussions.findById(discussion.getId())).isPresent();
        assertThat(service(request -> Mono.just(page("[]", 0, 1, "")))
                        .reconcileParent(mr)
                        .removed())
                .isEqualTo(1);
        assertThat(discussions.findById(discussion.getId())).isEmpty();
    }

    @Test
    void shouldDeleteNothingOnAnIncompleteListingAndStillReconcileTheNextParent() {
        var note = comment(issue, 5200);
        var other = comment(mr, 5201);
        AtomicInteger calls = new AtomicInteger();
        var service = service(request -> {
            if (request.url().getPath().contains("merge_requests")) return Mono.just(page("[]", 0, 1, ""));
            return calls.incrementAndGet() == 1
                    ? Mono.just(page(listed(issue, 3), 2, 1, "2"))
                    : Mono.just(ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE)
                            .build());
        });
        var result = service.reconcileRepository(null);
        assertThat(result.skipped()).isTrue();
        assertThat(result.removed()).isEqualTo(1);
        assertThat(notes.findById(note.getId())).isPresent();
        assertThat(notes.findById(other.getId())).isEmpty();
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

        var result = service.reconcileRepository(handle);

        assertThat(result.skipped()).isTrue();
        assertThat(result.removed()).isZero();
        assertThat(calls).hasValue(0);
        assertThat(notes.findById(note.getId())).isPresent();
        verify(handle).reportCancelled();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldReportEveryUnverifiedParentOfARepositoryInOneRecordWhenGitLabFailsEachRead(CapturedOutput output) {
        var issueNote = comment(issue, 5300);
        var mrNote = comment(mr, 5301);
        var service = service(request ->
                Mono.just(ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE).build()));

        var result = service.reconcileRepository(null);

        assertThat(result.skipped()).isTrue();
        assertThat(result.unverified()).isEqualTo(2);
        assertThat(notes.findById(issueNote.getId())).isPresent();
        assertThat(notes.findById(mrNote.getId())).isPresent();
        String summary = "GitLab note reconciliation incomplete, notes that could not be verified stay:"
                + " workspaceId=" + workspaceId + ", repositoryId=" + project.getId() + ", parentsUnverified=2";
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
                return Mono.just(page(listed(issue, 3), 2, 1, "2"));
            }
            return Mono.just(page(listed(issue, 4), 3, 2, ""));
        });
        assertThat(service.reconcileParent(issue).skipped()).isTrue();
        assertThat(notes.findById(existing.getId())).isPresent();
        var missingHeaders = service(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", "application/json")
                .body("[]")
                .build()));
        assertThat(missingHeaders.reconcileParent(issue).skipped()).isTrue();
        assertThat(notes.findById(existing.getId())).isPresent();
        assertThat(service(request -> {
                            comment(issue, 5304);
                            return Mono.just(page("[]", 0, 1, ""));
                        })
                        .reconcileParent(issue)
                        .removed())
                .isEqualTo(2);
        assertThat(notes.findByServerIdAndNativeId(serverId, note(5304))).isPresent();
    }

    @Test
    void shouldKeepEveryCandidateWhenADirectCheckFindsAMissedNoteOrFails() {
        var missing = comment(issue, 5400);
        var stillPresent = comment(issue, 5401);
        var complete = (ExchangeFunction) request -> Mono.just(page("[]", 0, 1, ""));
        var service = service(
                complete,
                request -> Mono.just(ClientResponse.create(
                                request.url().getPath().endsWith("/" + note(5401))
                                        ? HttpStatus.OK
                                        : HttpStatus.NOT_FOUND)
                        .build()));
        assertThat(service.reconcileParent(issue).skipped()).isTrue();
        assertThat(notes.findById(missing.getId())).isPresent();
        assertThat(notes.findById(stillPresent.getId())).isPresent();
        // Nothing was deleted, so nothing is remembered as deleted.
        assertThat(syncNote(issue, 5400).outcome()).isEqualTo(GitLabNoteProcessor.Outcome.STORED);
        assertThat(service(
                                complete,
                                request -> Mono.just(ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE)
                                        .build()))
                        .reconcileParent(issue)
                        .skipped())
                .isTrue();
        assertThat(notes.findById(missing.getId())).isPresent();
        assertThat(notes.findById(stillPresent.getId())).isPresent();
    }

    /** GitLab replicas can lag: the list names the new item while the parent reads still return the original. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepEveryNoteAndDiscussionWhenTheListingNamesAnotherParent(boolean mergeRequest) {
        var stored = storedNotes(mergeRequest);
        var service = service(request -> Mono.just(page("[{\"id\":9101,\"noteable_id\":9100}]", 1, 1, "")));

        var result = service.reconcileParent(stored.parent());

        assertThat(result).isEqualTo(new GitLabNoteReconciliationService.Outcome(0, true, 1));
        assertUntouched(stored);
        assertRefusedOnceAt(mergeRequest ? "merge_request_note_sweep" : "issue_note_sweep");
    }

    /** GitLab gave the number to another item without notes: the empty list and each 404 are not about the original. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepEveryNoteAndDiscussionWhenAnotherItemHoldsTheNumber(boolean mergeRequest) {
        var stored = storedNotes(mergeRequest);
        var noteReads = new AtomicInteger();
        var service = service(
                request -> Mono.just(page("[]", 0, 1, "")),
                request -> {
                    noteReads.incrementAndGet();
                    return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
                },
                request -> Mono.just(parent("{\"id\":9100}")));

        var result = service.reconcileParent(stored.parent());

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
    void shouldKeepEveryNoteAndDiscussionWhenTheNumberChangesHandsDuringConfirmation(boolean mergeRequest) {
        var stored = storedNotes(mergeRequest);
        List<String> missing = (mergeRequest ? Stream.of(5500, 5501, 5503, 5504) : Stream.of(5500, 5501))
                .map(number -> Long.toString(note(number)))
                .toList();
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

        var result = service.reconcileParent(stored.parent());

        assertThat(read).containsExactlyInAnyOrderElementsOf(missing);
        assertThat(result).isEqualTo(new GitLabNoteReconciliationService.Outcome(0, true, 1));
        assertUntouched(stored);
        assertRefusedOnceAt(mergeRequest ? "merge_request_note_sweep" : "issue_note_sweep");
    }

    @ParameterizedTest
    @MethodSource("unverifiableParents")
    void shouldKeepEveryNoteAndDiscussionWhenTheParentCannotBeVerified(
            boolean mergeRequest, HttpStatus status, String body) {
        var stored = storedNotes(mergeRequest);
        var service = service(
                request -> Mono.just(page("[]", 0, 1, "")),
                request -> Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build()),
                request -> Mono.just(ClientResponse.create(status)
                        .header("Content-Type", "application/json")
                        .body(body)
                        .build()));

        var result = service.reconcileParent(stored.parent());

        assertThat(result).isEqualTo(new GitLabNoteReconciliationService.Outcome(0, true, 1));
        assertUntouched(stored);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepEveryNoteAndDiscussionWhenOnlyTheLastParentReadFails(boolean mergeRequest) {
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

        var result = service.reconcileParent(stored.parent());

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
    void shouldRemoveAnEmptyDiscussionOnlyWhileTheStoredMergeRequestHoldsTheNumber() {
        var empty = discussion(mr);
        var listing = (ExchangeFunction) request -> Mono.just(page("[]", 0, 1, ""));
        var confirmation = (ExchangeFunction)
                request -> Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());

        var replaced = service(listing, confirmation, request -> Mono.just(parent("{\"id\":9100}")))
                .reconcileParent(mr);

        assertThat(replaced.skipped()).isTrue();
        assertThat(discussions.findById(empty.getId())).isPresent();

        var unchanged = service(listing).reconcileParent(mr);

        assertThat(unchanged.skipped()).isFalse();
        assertThat(discussions.findById(empty.getId())).isEmpty();
    }

    @Test
    void shouldNotReadTheParentWhenGitLabStillListsEveryStoredNote() {
        diffNote(discussion(mr), 2);
        var parentReads = new AtomicInteger();
        var service = service(
                request -> Mono.just(page(listed(mr, 2), 1, 1, "")),
                request -> Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build()),
                request -> {
                    parentReads.incrementAndGet();
                    return Mono.just(parent("{\"id\":" + mr.getNativeId() + "}"));
                });

        var result = service.reconcileParent(mr);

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
                    String item = "/api/v4/projects/" + project.getNativeId() + "/issues/1";
                    String asked = request.getUrl().encodedPath();
                    if (asked.equals(item + "/notes"))
                        return response.addHeader("X-Total", "0")
                                .addHeader("X-Page", "1")
                                .addHeader("X-Next-Page", "")
                                .body("[]")
                                .build();
                    if (asked.equals(item))
                        return response.body("{\"id\":" + issue.getNativeId() + ",\"description\":\""
                                        + "a".repeat(1_000_000) + "\"}")
                                .build();
                    return response.code(asked.equals(item + "/notes/" + note(5801)) ? 404 : 500)
                            .build();
                }
            });
            gitLab.start();
            var service =
                    service(workspaceId, gitLab.url("/").toString().replaceAll("/$", ""), () -> webClients.getObject());

            assertThat(service.reconcileParent(issue).removed()).isEqualTo(1);
        }
        assertThat(notes.findById(deleted.getId())).isEmpty();
    }

    /** Two notes and, on a merge request, a discussion on the changes with two more. */
    private record StoredNotes(
            GitLabWork parent, List<Note> notes, @Nullable Discussion discussion) {}

    private StoredNotes storedNotes(boolean mergeRequest) {
        GitLabWork parent = mergeRequest ? mr : issue;
        var stored = new ArrayList<>(List.of(comment(parent, 5500), comment(parent, 5501)));
        if (!mergeRequest) return new StoredNotes(parent, stored, null);
        var discussion = discussion(mr);
        stored.add(diffNote(discussion, 5503));
        stored.add(diffNote(discussion, 5504));
        return new StoredNotes(parent, stored, discussion);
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
        assertThat(notes.findListed(stored.parent().getId(), Instant.now()))
                .extracting(NoteRepository.Listed::getId)
                .containsExactlyInAnyOrderElementsOf(
                        stored.notes().stream().map(Note::getId).toList());
        if (stored.discussion() != null)
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM gitlab.note WHERE discussion_id=?",
                            Long.class,
                            stored.discussion().getId()))
                    .isEqualTo(2);
    }

    private Pass service(ExchangeFunction exchange) {
        return service(
                exchange,
                request -> Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build()));
    }

    /** The number still holds the stored parent. */
    private Pass service(ExchangeFunction exchange, ExchangeFunction confirmation) {
        return service(
                exchange,
                confirmation,
                request -> Mono.just(parent("{\"id\":"
                        + (request.url().getPath().contains("/merge_requests/") ? mr : issue).getNativeId() + "}")));
    }

    private Pass service(ExchangeFunction exchange, ExchangeFunction confirmation, ExchangeFunction parent) {
        return service(workspaceId, exchange, confirmation, parent);
    }

    /** The other workspace reconciles in a job of its own, because nothing changes the workspace of a caller. */
    private GitLabNoteReconciliationService.Outcome reconciledIn(
            long other, ExchangeFunction exchange, ExchangeFunction confirmation, ExchangeFunction parent) {
        return fixtureSql.anotherCaller(
                () -> service(other, exchange, confirmation, parent).reconcileParent(mr));
    }

    private Pass service(
            long workspace, ExchangeFunction exchange, ExchangeFunction confirmation, ExchangeFunction parent) {
        return service(
                workspace,
                providers.findById(serverId).orElseThrow().getServerUrl(),
                () -> WebClient.builder().exchangeFunction(request -> {
                    assertThat(request.url().getRawPath())
                            .startsWith("/api/v4/projects/" + project.getNativeId() + "/");
                    if (request.url().getPath().matches(".*/(issues|merge_requests)/1"))
                        return parent.exchange(request);
                    return request.url().getPath().matches(".*/notes/[0-9]+")
                            ? confirmation.exchange(request)
                            : exchange.exchange(request);
                }));
    }

    private Pass service(long workspace, String serverUrl, GitLabWebClients clients) {
        var credentials = new ConnectedWorkspaces();
        var grant = OrganizationJobs.workspace(workspace)
                .call(() -> projectAdmission.capture(workspace, project))
                .orElseThrow()
                .connection()
                .fencingToken();
        var source = ActiveConnectionFixtures.gitLab(grant.connectionId(), 41L, serverUrl);
        credentials.connect(workspace, ActiveConnectionFixtures.withGrant(source, grant), "stored-token");
        var gitlab = GitLabCallsFixture.over(credentials, clients);
        when(access.mayWrite(workspace, project)).thenReturn(true);
        var properties = new GitLabSyncProperties(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ZERO);
        var service = new GitLabNoteReconciliationService(
                access,
                projectAdmission,
                deletedComments,
                issues,
                mergeRequests,
                notes,
                discussions,
                new GitLabNoteClient(gitlab, properties, new GitLabItemIdentity(meters)),
                removal,
                transactions,
                Clock.systemUTC());
        return new Pass(workspace, project, service);
    }

    private record Pass(long workspace, Project project, GitLabNoteReconciliationService service) {
        GitLabNoteReconciliationService.Outcome reconcileParent(GitLabWork parent) {
            return OrganizationJobs.workspace(workspace)
                    .call(() -> service.reconcileParent(workspace, project, parent, null));
        }

        GitLabNoteReconciliationService.Outcome reconcileRepository(@Nullable SyncExecutionHandle handle) {
            return OrganizationJobs.workspace(workspace)
                    .call(() -> service.reconcileRepository(workspace, project, handle));
        }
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

    /** The answer of GitLab that lists one note of the work. */
    private String listed(GitLabWork parent, int number) {
        return "[{\"id\":" + note(number) + ",\"noteable_id\":" + parent.getNativeId() + "}]";
    }

    private long note(int number) {
        return firstNote + number;
    }

    private ScmReviewFixtures.SharedComment delivered(ApplicationContext context) {
        var work = new ScmReviewFixtures.Work(
                issue.getId(),
                project.getId(),
                author,
                Objects.requireNonNull(issue.getTitle()),
                issue.getDescription());
        return delivered(context, work);
    }

    private ScmReviewFixtures.SharedComment delivered(ApplicationContext context, ScmReviewFixtures.Work work) {
        var place = new StoredWorkFixtures.Place(
                false,
                project.getId(),
                serverId,
                project.getNativeId(),
                project.getPathWithNamespace(),
                Objects.requireNonNull(project.getWebUrl()));
        return fixtureSql.anotherCaller(() -> ScmReviewFixtures.deliveredToBoth(
                context,
                workspaceId,
                place,
                work,
                "note:" + note(5001),
                mr.getId().equals(work.id()) ? "note:" + note(5003) : null));
    }

    /** A note on the work itself. */
    private Note comment(GitLabWork parent, int number) {
        return notes.saveAndFlush(unsaved(parent, number));
    }

    /** A note on a line of the changes. */
    private Note diffNote(Discussion discussion, int number) {
        var note = unsaved(mr, number);
        note.setDiscussion(discussion);
        note.setNewPath("file.java");
        note.setNewLine(3);
        return notes.saveAndFlush(note);
    }

    private Note unsaved(GitLabWork parent, int number) {
        var note = new Note();
        note.setServerId(serverId);
        note.setNativeId(note(number));
        note.setWork(parent);
        note.setAuthor(reviewer);
        note.setBody("Note " + number);
        note.setWebUrl("https://gitlab.com/note/" + number);
        note.setCreatedAt(Instant.now().minus(Duration.ofHours(1)));
        return note;
    }
}

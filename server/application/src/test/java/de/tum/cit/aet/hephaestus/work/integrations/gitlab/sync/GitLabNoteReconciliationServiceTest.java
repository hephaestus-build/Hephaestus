package de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync.GitLabNoteReconciliationService.Outcome;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.NoteIdProjection;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItems;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.DeletedComments;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongConsumer;
import java.util.function.Predicate;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

/** A pass over the notes of a project while GitLab is down, and while the token is renewed. */
@Tag("unit")
class GitLabNoteReconciliationServiceTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final int PARENTS = 100;

    @Mock
    private IssueRepository issues;

    @Mock
    private IssueCommentRepository comments;

    @Mock
    private GitLabProjectAdmission admission;

    @Mock
    private GitLabOrganizationLinkService links;

    @Mock
    private TransactionTemplate transactions;

    private GitLabProjectAdmission.ProjectRead read;
    private final AtomicInteger requests = new AtomicInteger();
    private final Set<Long> answered = new HashSet<>();
    private final Repository repository = TestEntities.repository(500L, "team/notes");

    @BeforeEach
    void setUp() {
        repository.setNativeId(4001L);
        read = GitLabAdmissionTestFixtures.permit(admission, WORKSPACE, repository, 7L);
        when(links.mayWriteRepository(WORKSPACE, repository)).thenReturn(true);
        when(issues.findLiveNoteParentIds(500L))
                .thenReturn(LongStream.rangeClosed(1, PARENTS).boxed().toList());
        when(issues.findLiveNoteParent(eq(500L), anyLong())).thenAnswer(call -> {
            long number = call.getArgument(1);
            var parent = new Issue();
            parent.setId(number);
            parent.setNumber((int) number);
            parent.setNativeId(100 + number);
            parent.setRepository(repository);
            return Optional.of(parent);
        });
    }

    @Test
    void shouldStopAfterTheSecondParentWhenGitLabIsDown() {
        haveOneNote(parent -> true);

        var outcome = service(parent -> false).reconcileRepository(WORKSPACE, repository, null);

        assertThat(outcome).isEqualTo(new Outcome(0, true, 2));
        assertThat(requests).as("three attempts for each of the two reads").hasValue(2 * 3);
    }

    /** A parent without notes asks GitLab nothing, so it does not say that GitLab answers again. */
    @Test
    void shouldAlsoStopWhenParentsWithoutNotesStandBetween() {
        haveOneNote(parent -> parent % 2 == 0);

        service(parent -> false).reconcileRepository(WORKSPACE, repository, null);

        assertThat(requests).hasValue(2 * 3);
    }

    @Test
    void shouldCheckTheOtherParentsWhenASingleOneAlwaysFails() {
        haveOneNote(parent -> true);

        var outcome = service(parent -> parent != 3).reconcileRepository(WORKSPACE, repository, null);

        assertThat(outcome).isEqualTo(new Outcome(0, true, 1));
        assertThat(requests).hasValue(PARENTS - 1 + 3);
    }

    @Test
    void shouldCheckTheParentsBehindTwoNeighboursThatAlwaysFailInALaterPass() {
        haveOneNote(parent -> true);
        var reconciliation = service(parent -> parent != 3 && parent != 4);

        for (int pass = 0; pass < 50; pass++) reconciliation.reconcileRepository(WORKSPACE, repository, null);

        assertThat(answered).hasSize(PARENTS - 2);
    }

    /** The notes of the parent that was read during the renewal wait for the next pass. */
    @Test
    void shouldRemoveTheNotesOfTheParentsBehindARenewalOfTheToken() {
        haveOneNote(parent -> true);
        var duringTheRenewal = new AtomicLong();
        var notes = notesWithoutTheStoredOne(parent -> {
            if (duringTheRenewal.compareAndSet(0, parent)) GitLabAdmissionTestFixtures.renew(admission, read);
        });
        beforeEachRemoval(() -> {});

        service(notes).reconcileRepository(WORKSPACE, repository, null);

        verify(comments, times(PARENTS - 1)).deleteReconciled(anyLong(), any());
        verify(comments, never()).deleteReconciled(eq(duringTheRenewal.get()), any());
    }

    @Test
    void shouldAskNothingMoreWhenTheConnectionEnds() {
        haveOneNote(parent -> true);
        var asked = new AtomicInteger();
        var notes = mock(GitLabNoteClient.class);
        when(notes.listNotes(any(), anyString(), any(), any())).thenAnswer(call -> {
            asked.incrementAndGet();
            doReturn(false).when(admission).hold(read);
            doThrow(new ConnectionEndedException(WORKSPACE)).when(admission).renewed(read);
            return Set.of();
        });

        service(notes).reconcileRepository(WORKSPACE, repository, null);

        assertThat(asked).hasValue(1);
        verify(comments, never()).deleteReconciled(anyLong(), any());
    }

    @Test
    void shouldGoOnWhenAParentIsDeletedAfterThePassListedIt() {
        haveOneNote(parent -> true);
        when(issues.findLiveNoteParent(500L, 3L)).thenReturn(Optional.empty());

        var outcome = service(parent -> true).reconcileRepository(WORKSPACE, repository, null);

        assertThat(outcome).isEqualTo(new Outcome(0, false, 0));
        assertThat(answered).hasSize(PARENTS - 1);
    }

    @Test
    void shouldLoadNoOtherParentAfterACancel() {
        var handle = mock(SyncExecutionHandle.class);
        when(comments.findNoteIdsByParentId(anyLong(), any())).thenAnswer(call -> {
            when(handle.stopsHere()).thenReturn(true);
            return List.of();
        });

        var outcome = service(parent -> true).reconcileRepository(WORKSPACE, repository, handle);

        assertThat(outcome).isEqualTo(new Outcome(0, true, 0));
        verify(issues, times(1)).findLiveNoteParent(eq(500L), anyLong());
    }

    @Test
    void shouldNotBeCompleteWhenACancelStopsTheRemovalAtTheLastParent() {
        when(issues.findLiveNoteParentIds(500L)).thenReturn(List.of(1L));
        haveOneNote(parent -> true);
        var handle = mock(SyncExecutionHandle.class);
        var notes = notesWithoutTheStoredOne(parent -> {});
        beforeEachRemoval(() -> when(handle.stopsHere()).thenReturn(true));

        var outcome = service(notes).reconcileRepository(WORKSPACE, repository, handle);

        assertThat(outcome).isEqualTo(new Outcome(0, true, 0));
        verify(comments, never()).deleteReconciled(anyLong(), any());
    }

    /** GitLab no longer has the note of any parent. {@code whileListing} runs while it lists the notes of a parent. */
    private GitLabNoteClient notesWithoutTheStoredOne(LongConsumer whileListing) {
        var notes = mock(GitLabNoteClient.class);
        when(notes.listNotes(any(), anyString(), any(), any())).thenAnswer(call -> {
            whileListing.accept(call.<Issue>getArgument(2).getId());
            return Set.of();
        });
        when(notes.confirmParent(any(), any(), any())).thenReturn(true);
        when(notes.confirmMissingNotes(any(), anyString(), anyInt(), anyBoolean(), any(), any()))
                .thenReturn(true);
        return notes;
    }

    private void beforeEachRemoval(Runnable action) {
        when(transactions.execute(any())).thenAnswer(call -> {
            action.run();
            return call.<TransactionCallback<?>>getArgument(0).doInTransaction(mock(TransactionStatus.class));
        });
    }

    private void haveOneNote(Predicate<Long> parents) {
        when(comments.findNoteIdsByParentId(anyLong(), any())).thenAnswer(call -> {
            long parent = call.getArgument(0);
            return parents.test(parent) ? List.of(new StoredNote(parent, 9000 + parent)) : List.of();
        });
    }

    /** GitLab lists the stored note of each parent that it answers for. */
    private GitLabNoteReconciliationService service(Predicate<Long> answers) {
        var connections = new ConnectedWorkspaces();
        var source = read.connection();
        connections.connect(
                WORKSPACE, ActiveConnectionFixtures.gitLab(source.connectionId(), 41L, source.serverUrl()), "token");
        var gitlab = GitLabCallsFixture.answeredBy(connections, request -> {
            requests.incrementAndGet();
            String path = request.url().getPath();
            long parent = Long.parseLong(path.replaceFirst(".*/issues/(\\d+)/notes", "$1"));
            if (!answers.test(parent))
                return Mono.just(
                        ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE).build());
            answered.add(parent);
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json")
                    .header("X-Total", "1")
                    .header("X-Page", "1")
                    .header("X-Next-Page", "")
                    .body("[{\"id\":" + (9000 + parent) + ",\"noteable_id\":" + (100 + parent) + "}]")
                    .build());
        });
        var properties = new GitLabSyncProperties(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ZERO);
        return service(new GitLabNoteClient(gitlab, properties, new GitLabItemIdentity(new SimpleMeterRegistry())));
    }

    private GitLabNoteReconciliationService service(GitLabNoteClient notes) {
        return new GitLabNoteReconciliationService(
                issues,
                comments,
                mock(PullRequestReviewCommentRepository.class),
                mock(PullRequestReviewThreadRepository.class),
                notes,
                transactions,
                links,
                mock(ApplicationEventPublisher.class),
                Clock.systemUTC(),
                admission,
                mock(DeletedItems.class),
                mock(DeletedComments.class));
    }

    private record StoredNote(Long id, Long nativeId) implements NoteIdProjection {
        @Override
        public Long getId() {
            return id;
        }

        @Override
        public Long getNativeId() {
            return nativeId;
        }
    }
}

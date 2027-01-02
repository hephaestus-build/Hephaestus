package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.DeletedComments;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.DiscussionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabNoteRemoval;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.NoteRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectWriteAccess;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.GitLabNoteReconciliationService.Outcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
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
    private GitLabIssueRepository issues;

    @Mock
    private NoteRepository comments;

    @Mock
    private GitLabNoteRemoval removal;

    @Mock
    private GitLabProjectAdmission admission;

    @Mock
    private GitLabProjectWriteAccess links;

    @Mock
    private TransactionTemplate transactions;

    @Mock
    private DeletedComments receipts;

    private GitLabProjectAdmission.ProjectRead read;
    private final AtomicInteger requests = new AtomicInteger();
    private final Set<Long> answered = new HashSet<>();
    private final Project repository = new Project();

    @BeforeEach
    void setUp() {
        repository.setId(500L);
        repository.setPathWithNamespace("team/notes");
        repository.setServerId(1L);
        repository.setNativeId(4001L);
        read = GitLabAdmissionTestFixtures.permit(admission, WORKSPACE, repository, 7L);
        when(links.mayWrite(WORKSPACE, repository)).thenReturn(true);
        var parents = LongStream.rangeClosed(1, PARENTS).mapToObj(this::parent).toList();
        when(issues.findLive(500L)).thenReturn(parents);
    }

    private GitLabIssue parent(long number) {
        var parent = new GitLabIssue();
        parent.setId(number);
        parent.setIid((int) number);
        parent.setNativeId(100 + number);
        parent.setProject(repository);
        return parent;
    }

    @Test
    void confirmsOnlyAbsentNotesFromThisWorkspacesReceiptsWhenTheMirrorIsEmpty() {
        when(receipts.present(eq(WORKSPACE), anyLong()))
                .thenAnswer(call -> call.<Long>getArgument(1) == 2L
                        ? List.of("note:67", "note:67", "note:92", "issue:8", "note:007", "note:-7")
                        : List.of());
        var client = mock(GitLabNoteClient.class);
        when(client.listNotes(eq(read), anyString(), any(), any())).thenReturn(Set.of(92L));
        when(client.confirmParent(eq(read), any(), any())).thenReturn(true);
        when(client.confirmMissingNotes(eq(read), anyString(), eq(2), eq(false), eq(List.of(67L)), any()))
                .thenReturn(true);

        assertThat(service(client)
                        .reconcileRepository(WORKSPACE, repository, null)
                        .unverified())
                .isZero();

        verify(receipts).mark(WORKSPACE, 2L, List.of("note:67"));
        verify(removal, never()).remove(any(), any(), any(), anyLong(), any());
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

        verify(removal, times(PARENTS - 1)).remove(any(), any(), any(), eq(WORKSPACE), any());
        verify(removal, never())
                .remove(
                        argThat(parent -> parent.getId() == duringTheRenewal.get()),
                        any(),
                        any(),
                        eq(WORKSPACE),
                        any());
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
        verify(removal, never()).remove(any(), any(), any(), anyLong(), any());
    }

    @Test
    void shouldGoOnWhenAParentIsDeletedAfterThePassListedIt() {
        haveOneNote(parent -> parent != 3L);

        var outcome = service(parent -> true).reconcileRepository(WORKSPACE, repository, null);

        assertThat(outcome).isEqualTo(new Outcome(0, false, 0));
        assertThat(answered).hasSize(PARENTS - 1);
    }

    @Test
    void shouldLoadNoOtherParentAfterACancel() {
        var handle = mock(SyncExecutionHandle.class);
        when(comments.findListed(anyLong(), any())).thenAnswer(call -> {
            when(handle.stopsHere()).thenReturn(true);
            return List.of();
        });

        var outcome = service(parent -> true).reconcileRepository(WORKSPACE, repository, handle);

        assertThat(outcome).isEqualTo(new Outcome(0, true, 0));
        verify(comments, times(1)).findListed(anyLong(), any());
    }

    @Test
    void shouldNotBeCompleteWhenACancelStopsTheRemovalAtTheLastParent() {
        when(issues.findLive(500L)).thenReturn(List.of(parent(1)));
        haveOneNote(parent -> true);
        var handle = mock(SyncExecutionHandle.class);
        var notes = notesWithoutTheStoredOne(parent -> {});
        beforeEachRemoval(() -> when(handle.stopsHere()).thenReturn(true));

        var outcome = service(notes).reconcileRepository(WORKSPACE, repository, handle);

        assertThat(outcome).isEqualTo(new Outcome(0, true, 0));
        verify(removal, never()).remove(any(), any(), any(), anyLong(), any());
    }

    /** GitLab no longer has the note of any parent. {@code whileListing} runs while it lists the notes of a parent. */
    private GitLabNoteClient notesWithoutTheStoredOne(LongConsumer whileListing) {
        var notes = mock(GitLabNoteClient.class);
        when(notes.listNotes(any(), anyString(), any(), any())).thenAnswer(call -> {
            whileListing.accept(call.<GitLabIssue>getArgument(2).getId());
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
        when(comments.findListed(anyLong(), any())).thenAnswer(call -> {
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
                links,
                admission,
                receipts,
                issues,
                mock(MergeRequestRepository.class),
                comments,
                mock(DiscussionRepository.class),
                notes,
                removal,
                transactions,
                Clock.systemUTC());
    }

    private record StoredNote(long getId, long getNativeId) implements NoteRepository.Listed {
        @Override
        public boolean isOnChanges() {
            return false;
        }
    }
}

package de.tum.cit.aet.hephaestus.work.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.work.evidence.EvidenceWriters;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.work.evidence.Retention;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.evidence.StepDetails;
import de.tum.cit.aet.hephaestus.work.evidence.pin.adapter.ArtifactErasure;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

@ExtendWith(RealAuthIntegrationTest.FirstOrganization.class)
class StepDetailErasureIntegrationTest extends BaseIntegrationTest {
    private static final String KEY = "step";

    @Autowired
    private ArtifactRecords records;

    @Autowired
    private ArtifactErasure erasure;

    @Autowired
    private PersonDataCopyFence fence;

    @Autowired
    private ConversationContextLocks context;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    private final long workspace = positiveId();
    private final long other = positiveId();
    private final long person = positiveId();
    private final long writerAccount = positiveId();
    private final UUID review = UUID.randomUUID();
    private final UUID detail = UUID.randomUUID();
    private final InMemoryEvidenceObjects objects = new InMemoryEvidenceObjects();

    /** The bucket has the object, but the run died before it could publish it. */
    @BeforeEach
    void keepAnUnpublishedDetailInTwoWorkspaces() {
        jdbc.update("INSERT INTO account(id,display_name) VALUES (?,'Author')", person);
        for (long id : List.of(workspace, other)) {
            String slug = "proof-" + id;
            jdbc.update("""
                    INSERT INTO workspace(id,account_login,account_type,display_name,slug,status)
                    VALUES (?,?,'ORG',?,?,'ACTIVE')
                    """, id, slug, slug, slug);
            var metadata = new ArtifactIndex.Metadata(
                    "input",
                    ArtifactIndex.DETAIL,
                    JsonNodeFactory.instance.objectNode().put("digest", "private"),
                    1,
                    List.of(person),
                    List.of("origin/item"),
                    review);
            assertThat(records.begin(id, KEY, detail, Instant.now().plusSeconds(86_400), metadata))
                    .isTrue();
            objects.put(id, detail, new byte[1]);
        }
    }

    @AfterEach
    void removeTheWorkspaces() {
        jdbc.update("DELETE FROM account WHERE id IN (?,?)", person, writerAccount);
        for (long id : List.of(workspace, other)) {
            transactions.executeWithoutResult(_ -> {
                owners.ofWorkspaceJob(id);
                jdbc.update("DELETE FROM artifact WHERE workspace_id=?", id);
            });
            jdbc.update("DELETE FROM workspace WHERE id=? AND slug=?", id, "proof-" + id);
        }
    }

    @UnboundEntryPoint
    @Test
    void shouldFinishADeletionThatStoppedBeforeTheSweep() {
        records.retireDetails(workspace, List.of(review));
        assertRetired(workspace);
        assertThat(objects.recover(workspace, detail)).isPresent();
        var failing = new InMemoryEvidenceObjects() {
            @Override
            public void erase(long workspaceId, UUID id) {
                throw new IllegalStateException("Bucket unavailable");
            }
        };
        assertThatThrownBy(() -> sweep(failing)).isInstanceOf(IllegalStateException.class);
        assertThat(objects.recover(workspace, detail)).isPresent();

        sweep(objects);

        assertThat(objects.recover(workspace, detail)).isEmpty();
        assertThat(records.due(workspace, 20)).isEmpty();
        assertUntouched(other);
    }

    @Test
    void shouldEndTheCopiesOfAnItemInTwoWorkspacesTogetherWithItsDeletion() {
        transactions.executeWithoutResult(deletion -> {
            erase();
            deletion.setRollbackOnly();
        });
        for (long id : List.of(workspace, other)) assertUntouched(id);

        transactions.executeWithoutResult(_ -> erase());
        for (long id : List.of(workspace, other)) assertRetired(id);
    }

    private void erase() {
        for (long id : List.of(workspace, other)) {
            // The deletion holds each workspace's context until it ends.
            context.exclude(List.of(id));
            erasure.erased(new SourceErased(id, "origin/item"));
        }
    }

    @UnboundEntryPoint
    @Test
    void shouldEndOnlyTheNamedStep() {
        records.retireRequests(workspace, List.of("another step"));
        assertUntouched(workspace);

        records.retireRequests(workspace, List.of(KEY));
        records.retireRequests(workspace, List.of(KEY));

        assertRetired(workspace);
        sweep(objects);
        assertThat(objects.recover(workspace, detail)).isEmpty();
        assertUntouched(other);
    }

    @UnboundEntryPoint
    @Test
    void shouldRemoveAnAbandonedDetailAfterTheRecoveryWindow() {
        sweep(objects);
        assertUntouched(workspace);

        age(workspace, "created_at=now()-interval '6 minutes'");
        sweep(objects);

        assertThat(records.find(workspace, KEY).orElseThrow().state()).isEqualTo("expired");
        assertThat(records.find(workspace, KEY).orElseThrow().metadata()).isNull();
        assertThat(objects.recover(workspace, detail)).isEmpty();
        assertThat(records.due(workspace, 20)).isEmpty();
        assertUntouched(other);
    }

    @UnboundEntryPoint
    @Test
    void shouldRemoveAnUnpublishedDetailAtOnceWhenThePersonIsErased() {
        var store = (PersonDataCatalog.Store) erasure.contributors().getFirst();
        var scope = new PersonScope(person, List.of(), List.of());
        transactions.executeWithoutResult(_ -> {
            owners.ofJob(person);
            assertThat(store.erase(store.select(scope), scope)).isEqualTo(2);
        });
        for (long id : List.of(workspace, other)) assertRetired(id);

        sweep(objects);

        for (long id : List.of(workspace, other))
            assertThat(objects.recover(id, detail)).isEmpty();
    }

    /** The check of the source answered before the purge, so only the write itself can still refuse. */
    @Test
    void shouldKeepNoTextOfARunWhenItsWorkspaceIsPurgedWhileItIsKept() {
        var run = UUID.randomUUID();
        var purgeAtTheNextCheck = new AtomicBoolean();
        var sources = mock(SourceOperations.class);
        when(sources.permits(any(), any(), any(), any())).thenAnswer(_ -> {
            if (purgeAtTheNextCheck.get()) purge();
            return true;
        });
        when(sources.capture(any(), any(), any()))
                .thenReturn(Optional.of(new SourceOperations.Snapshot(
                        "a",
                        Instant.now(),
                        Instant.now().plusSeconds(3600),
                        List.of("origin/item"),
                        List.of(person),
                        List.of(new SourceOperations.Section("record", "complete", List.of(), List.of())),
                        "proof")));
        var evidence = new EvidenceService(sources, records, objects, fence, Clock.systemUTC(), mock());
        var pin = evidence.pin(
                new PinnedSources.Access(workspace, person, "review", review.toString(), 1, "PERSONAL"),
                review,
                4,
                "a");
        var details = new StepDetailService(evidence, records, fence, Clock.systemUTC());
        var access = new PinnedSources.Access(workspace, person, "run", run.toString(), 1, "PERSONAL");
        String before = "b".repeat(64);
        details.keepDetail(access, review, run, pin, new StepDetails.DetailPart(before, before, 1, 1, "text"));

        purgeAtTheNextCheck.set(true);
        String late = "c".repeat(64);
        assertThatThrownBy(() -> details.keepDetail(
                        access, review, run, pin, new StepDetails.DetailPart(late, late, 1, 1, "late")))
                .isInstanceOf(RuntimeException.class);

        assertThat(records.find(workspace, EvidenceKeys.detailKey(run, late, 1)))
                .as("the late text")
                .isEmpty();
        assertThat(records.find(workspace, EvidenceKeys.detailKey(run, before, 1))
                        .orElseThrow()
                        .state())
                .as("the text from before the purge")
                .isEqualTo("deleted");
    }

    /** What the purge of a workspace does to its row and to its copies, in one transaction. */
    private void purge() {
        transactions.executeWithoutResult(_ -> {
            jdbc.queryForList("SELECT id FROM workspace WHERE id=? FOR UPDATE", workspace);
            records.purge(workspace);
            jdbc.update("UPDATE workspace SET status='PURGED' WHERE id=?", workspace);
        });
    }

    /** The writer of a comment had no account when the review captured it, so the copies name only the identity. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRemoveTheTextsOfAWriterWithoutAnAccountAtCapture(boolean linkedLater) {
        var writer = new PersonIdentity(positiveId(), "42", null);
        var run = UUID.randomUUID();
        var sources = mock(SourceOperations.class);
        when(sources.permits(any(), any(), any(), any())).thenReturn(true);
        when(sources.capture(any(), any(), any()))
                .thenReturn(Optional.of(new SourceOperations.Snapshot(
                        "a",
                        Instant.now(),
                        Instant.now().plusSeconds(3600),
                        List.of("origin/item", SourceDependencies.writer(writer)),
                        List.of(person),
                        List.of(new SourceOperations.Section("record", "complete", List.of(), List.of())),
                        "proof")));
        var evidence = new EvidenceService(sources, records, objects, fence, Clock.systemUTC(), mock());
        var pin = evidence.pin(
                new PinnedSources.Access(workspace, person, "review", review.toString(), 1, "PERSONAL"),
                review,
                4,
                "a");
        String step = "b".repeat(64);
        new StepDetailService(evidence, records, fence, Clock.systemUTC())
                .keepDetail(
                        new PinnedSources.Access(workspace, person, "run", run.toString(), 1, "PERSONAL"),
                        review,
                        run,
                        pin,
                        new StepDetails.DetailPart(step, step, 1, 1, "text"));
        var store = (PersonDataCatalog.Store) erasure.contributors().getFirst();
        if (linkedLater) jdbc.update("INSERT INTO account(id,display_name) VALUES (?,'Writer')", writerAccount);
        Long account = linkedLater ? writerAccount : null;
        var scope = new PersonScope(account, List.of(writer), List.of());

        var named = transactions.execute(_ -> {
            if (account != null) owners.ofJob(account);
            var selection = store.select(scope);
            store.erase(selection, scope);
            return selection.rows().stream()
                    .map(row -> UUID.fromString(row.columns().get("id")))
                    .toList();
        });
        assertThat(named).hasSize(2).doesNotContain(detail);
        assertThat(named)
                .allSatisfy(id -> assertThat(objects.recover(workspace, id)).isPresent());
        sweep(objects);

        assertThat(named)
                .allSatisfy(id -> assertThat(objects.recover(workspace, id)).isEmpty());
        assertUntouched(workspace);
        assertUntouched(other);
    }

    /**
     * The run got words from an earlier review, and a later run continues its step. The copies of both name the writer.
     * The proof of the copy stays as it was, because the work need not name the writer.
     */
    @Test
    void shouldRemoveTheTextsOfARunThatGotTheWordsOfAWriterBesideItsCopy() {
        var writer = new PersonIdentity(positiveId(), "42", null);
        long account = writerAccount;
        jdbc.update("INSERT INTO account(id,display_name) VALUES (?,'Writer')", account);
        var sources = mock(SourceOperations.class);
        when(sources.permits(any(), any(), any(), any())).thenReturn(true);
        when(sources.capture(any(), any(), any()))
                .thenReturn(Optional.of(new SourceOperations.Snapshot(
                        "a",
                        Instant.now(),
                        Instant.now().plusSeconds(3600),
                        List.of("origin/item", "seal"),
                        List.of(person),
                        List.of(new SourceOperations.Section("record", "complete", List.of(), List.of())),
                        "proof")));
        var evidence = new EvidenceService(sources, records, objects, fence, Clock.systemUTC(), mock());
        var details = new StepDetailService(evidence, records, fence, Clock.systemUTC());
        String step = "b".repeat(64);
        var told = kept(evidence, details, step, List.of());
        var before = records.find(workspace, EvidenceKeys.request(told.review(), 4));
        var words = new EvidenceWriters.Writers(Set.of(SourceDependencies.writer(writer)), Set.of(account));
        for (int again = 0; again < 2; again++)
            transactions.executeWithoutResult(_ -> records.addWriters(workspace, told.pin(), words));
        assertThat(records.find(workspace, EvidenceKeys.request(told.review(), 4)))
                .isEqualTo(before);
        String next = "c".repeat(64);
        details.keepDetail(told.access(), told.review(), told.run(), told.pin(), part(next));
        var later = kept(evidence, details, step, List.of(new StepDetails.KeptDetail(told.run(), next)));
        var store = (PersonDataCatalog.Store) erasure.contributors().getFirst();
        var byIdentity = new PersonScope(null, List.of(writer), List.of());
        var byAccount = new PersonScope(account, List.of(), List.of());

        transactions.executeWithoutResult(_ -> {
            owners.ofJob(account);
            assertThat(store.select(byAccount).rows()).hasSize(3);
        });
        transactions.executeWithoutResult(_ -> store.erase(store.select(byIdentity), byIdentity));

        assertThat(records.find(workspace, EvidenceKeys.request(told.review(), 4))
                        .orElseThrow()
                        .state())
                .isEqualTo("deleted");
        for (var text :
                List.of(EvidenceKeys.detailKey(told.run(), next, 1), EvidenceKeys.detailKey(later.run(), step, 1)))
            assertThat(records.find(workspace, text).orElseThrow().state()).isEqualTo("deleted");
        assertUntouched(workspace);
    }

    private record Kept(UUID review, UUID run, JsonNode pin, PinnedSources.Access access) {}

    /** A new review of the item, with a step that repeats {@code continued}. */
    private Kept kept(
            EvidenceService evidence, StepDetailService details, String step, List<StepDetails.KeptDetail> continued) {
        var id = UUID.randomUUID();
        var run = UUID.randomUUID();
        var pin = evidence.pin(
                new PinnedSources.Access(workspace, person, "review", id.toString(), 1, "PERSONAL"), id, 4, "a");
        var access = new PinnedSources.Access(workspace, person, "run", run.toString(), 1, "PERSONAL");
        details.keepDetail(access, id, run, pin, part(step), continued);
        return new Kept(id, run, pin, access);
    }

    private static StepDetails.DetailPart part(String step) {
        return new StepDetails.DetailPart(step, step, 1, 1, "text");
    }

    private enum End {
        PERSON,
        MESSAGE,
        DOCUMENT,
        CONNECTION
    }

    /** A saved case keeps its copy for up to 30 days. Each of these ends removes the words before that. */
    @UnboundEntryPoint
    @ParameterizedTest
    @EnumSource(End.class)
    void shouldRemoveTheCopyOfASavedCaseWithItsPersonItsSourceAndItsConnection(End end) {
        var message = "a message of the thread";
        var document = SourceDependencies.item(workspace, 4);
        var connection = SourceDependencies.connection(workspace, 31, "OUTLINE");
        var sources = mock(SourceOperations.class);
        when(sources.permits(any(), any(), any(), any())).thenReturn(true);
        when(sources.captureCase(any(), any(), any()))
                .thenReturn(Optional.of(new SourceOperations.Snapshot(
                        "a",
                        Instant.now(),
                        Instant.now().plusSeconds(60),
                        List.of(message, document, connection),
                        List.of(person),
                        List.of(new SourceOperations.Section("record", "complete", List.of(), List.of())),
                        "proof")));
        var saved = UUID.randomUUID();
        long admin = positiveId();
        var access = new PinnedSources.Access(workspace, admin, "case", saved.toString(), 1, "OPERATIONAL");
        var evidence = new EvidenceService(sources, records, objects, fence, Clock.systemUTC(), mock());
        var copy = UUID.fromString(
                evidence.saveCase(access, saved, 4, "a").at("/manifest/id").asString());
        erased(SourceDependencies.item(workspace, 6));
        sweep(objects);
        assertThat(objects.recover(workspace, copy)).isPresent();

        switch (end) {
            case PERSON -> {
                var store = (PersonDataCatalog.Store) erasure.contributors().getFirst();
                var scope = new PersonScope(person, List.of(), List.of());
                transactions.executeWithoutResult(_ -> {
                    owners.ofJob(person);
                    store.erase(store.select(scope), scope);
                });
            }
            case MESSAGE -> erased(message);
            case DOCUMENT -> erased(document);
            case CONNECTION -> erased(connection);
        }

        var row = records.find(workspace, EvidenceKeys.request(saved, 4)).orElseThrow();
        assertThat(row.state()).isEqualTo("deleted");
        assertThat(row.metadata()).isNull();
        sweep(objects);
        assertThat(objects.recover(workspace, copy)).isEmpty();
    }

    private void erased(String dependency) {
        transactions.executeWithoutResult(_ -> {
            context.exclude(List.of(workspace));
            erasure.erased(new SourceErased(workspace, dependency));
        });
    }

    @UnboundEntryPoint
    @Test
    void shouldRemoveAnUnpublishedDetailAtOnceWhenTheWorkspaceIsErased() {
        transactions.executeWithoutResult(_ -> {
            owners.ofWorkspaceJob(workspace);
            erasure.deleteBoundRows(workspace);
        });
        assertRetired(workspace);
        jdbc.update("DELETE FROM workspace WHERE id=?", workspace);

        sweep(objects);

        assertThat(objects.recover(workspace, detail)).isEmpty();
        assertThat(records.due(workspace, 1)).isEmpty();
        assertUntouched(other);
    }

    private void sweep(InMemoryEvidenceObjects bucket) {
        var spaces = mock(Workspaces.class);
        when(spaces.allIds())
                .thenReturn(
                        jdbc.queryForList("SELECT id FROM workspace WHERE id IN (?,?)", Long.class, workspace, other));
        new ArtifactExpiry(
                        records,
                        bucket,
                        _ -> mock(CleanupRuns.Cleanup.class),
                        fence,
                        spaces,
                        Clock.systemUTC(),
                        new Retention(24, 90))
                .sweep();
    }

    /** Nobody can open or publish it, and it names nobody, before the sweep reaches the bucket. */
    private void assertRetired(long id) {
        assertThat(records.find(id, KEY).orElseThrow().state()).isEqualTo("deleted");
        assertThat(records.find(id, KEY).orElseThrow().metadata()).isNull();
        assertThat(records.publish(id, detail, "late")).isFalse();
        transactions.executeWithoutResult(_ -> {
            owners.ofWorkspaceJob(id);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM artifact_dependency WHERE workspace_id=? AND artifact_id=?",
                            Long.class,
                            id,
                            detail))
                    .isZero();
        });
    }

    private void assertUntouched(long id) {
        assertThat(records.find(id, KEY).orElseThrow().state()).isEqualTo("pending");
        assertThat(records.find(id, KEY).orElseThrow().metadata()).isNotNull();
        assertThat(objects.recover(id, detail)).isPresent();
    }

    private void age(long id, String change) {
        transactions.executeWithoutResult(_ -> {
            owners.ofWorkspaceJob(id);
            jdbc.update("UPDATE artifact SET " + change + " WHERE workspace_id=? AND id=?", id, detail);
        });
    }

    private static long positiveId() {
        return UUID.randomUUID().getLeastSignificantBits() & Long.MAX_VALUE;
    }
}

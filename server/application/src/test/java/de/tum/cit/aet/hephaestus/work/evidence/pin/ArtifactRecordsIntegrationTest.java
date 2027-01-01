package de.tum.cit.aet.hephaestus.work.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.work.evidence.ArtifactsRetiring;
import de.tum.cit.aet.hephaestus.work.evidence.Retention;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.work.evidence.pin.adapter.ArtifactErasure;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.PermissionDeniedDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

@ExtendWith(RealAuthIntegrationTest.FirstOrganization.class)
class ArtifactRecordsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ArtifactRecords records;

    @Autowired
    private ArtifactErasure erasure;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private SharedEventRecorder events;

    private List<ArtifactsRetiring> retiring(long workspace) {
        return events.of(ArtifactsRetiring.class, ArtifactsRetiring::workspaceId, workspace);
    }

    @Test
    void shouldIndexEveryDependencyBeforePublicationAndEraseOnlyTheMatchingWorkspace() {
        long left = positiveId();
        long right = positiveId();
        long owner = positiveId();
        long contributor = positiveId();
        long outsider = positiveId();
        UUID id = UUID.randomUUID();
        UUID review = UUID.randomUUID();
        UUID expired = UUID.randomUUID();
        UUID trace = UUID.randomUUID();
        String key = id.toString();
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("hephaestus_app");
        try {
            jdbc.update(
                    "INSERT INTO account(id,display_name) VALUES (?,'Owner'),(?,'Contributor'),(?,'Other')",
                    owner,
                    contributor,
                    outsider);
            for (long workspace : List.of(left, right)) {
                String slug = "proof-" + workspace;
                jdbc.update("""
                        INSERT INTO workspace(id,account_login,account_type,display_name,slug,status)
                        VALUES (?,?,'ORG',?,?,'ACTIVE')
                        """, workspace, slug, slug, slug);
            }
            Instant expiry = Instant.now().plusSeconds(1200);
            var pin = JsonNodeFactory.instance.objectNode().put("revision", "private");
            var metadata = new ArtifactIndex.Metadata(
                    "input",
                    "authority",
                    pin,
                    42,
                    List.of(owner, contributor),
                    List.of("origin/item", "origin/thread"),
                    review);
            assertThat(records.begin(left, key, id, expiry, metadata)).isTrue();
            assertThat(records.inWorkspace(
                            left,
                            () -> jdbc.queryForObject(
                                    "SELECT octet_length(object_key) FROM artifact WHERE workspace_id=? AND id=?",
                                    Integer.class,
                                    left,
                                    id)))
                    .isEqualTo(65);
            assertThat(records.begin(left, key, UUID.randomUUID(), expiry, metadata))
                    .isFalse();
            assertThat(records.begin(right, key, id, expiry, metadata)).isTrue();
            assertThat(records.hold(left, id)).isFalse();
            var store = (PersonDataCatalog.Store) erasure.contributors().getFirst();
            var person = new PersonScope(contributor, List.of(), List.of());
            assertThatThrownBy(() -> jdbc.queryForObject(
                            "SELECT count(*) FROM artifact WHERE workspace_id=? AND id=?", Long.class, left, id))
                    .isInstanceOf(PermissionDeniedDataAccessException.class)
                    .hasMessageContaining("no workspace is bound");
            assertThatThrownBy(() -> jdbc.queryForObject(
                            "SELECT count(*) FROM artifact_dependency WHERE workspace_id=? AND artifact_id=?",
                            Long.class,
                            left,
                            id))
                    .isInstanceOf(PermissionDeniedDataAccessException.class)
                    .hasMessageContaining("no workspace is bound");
            transactions.executeWithoutResult(
                    _ -> assertThatThrownBy(() -> store.select(person)).isInstanceOf(SecurityException.class));
            transactions.executeWithoutResult(_ -> {
                owners.ofJob(contributor);
                assertThatThrownBy(() -> erasure.deleteWorkspaceData(left)).isInstanceOf(SecurityException.class);
                assertThat(store.select(person).rows()).hasSize(2);
                assertThatThrownBy(() -> store.select(new PersonScope(owner, List.of(), List.of())))
                        .isInstanceOf(SecurityException.class);
                assertThat(jdbc.queryForObject("SELECT public.current_owner_account()", Long.class))
                        .isEqualTo(contributor);
                assertThat(jdbc.queryForObject("SELECT public.current_owner_workspace()", Long.class))
                        .isNull();
            });
            transactions.executeWithoutResult(_ -> {
                owners.ofJob(owner);
                assertThat(store.select(new PersonScope(owner, List.of(), List.of()))
                                .rows())
                        .hasSize(2);
            });
            assertThat(records.publish(left, id, "version")).isTrue();
            assertThat(records.hold(left, id)).isTrue();
            assertThat(records.find(left, key).orElseThrow().metadata()).isEqualTo(metadata);
            transactions.executeWithoutResult(_ -> {
                owners.ofBoardJob(left, 31);
                assertThat(records.hold(left, id)).isTrue();
                assertThat(jdbc.queryForObject("SELECT public.current_owner_board()", Long.class))
                        .isEqualTo(31);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM artifact WHERE workspace_id=?", Long.class, right))
                        .isZero();
            });
            transactions.executeWithoutResult(_ -> erasure.erased(new SourceErased(left, "peer/item")));
            assertThat(records.hold(left, id)).isTrue();
            var link = new ArtifactsRetiring.Link(review, id);
            var expected = new ArtifactsRetiring(left, List.of(link), ArtifactsRetiring.Reason.WITHDRAWN);
            transactions.executeWithoutResult(status -> {
                erasure.erased(new SourceErased(left, "origin/thread"));
                assertThat(retiring(left)).containsExactly(expected);
                status.setRollbackOnly();
            });
            assertThat(records.hold(left, id)).isTrue();
            assertThat(records.find(left, key).orElseThrow().metadata()).isEqualTo(metadata);
            events.clear();
            transactions.executeWithoutResult(_ -> erasure.erased(new SourceErased(left, "origin/thread")));
            assertThat(records.hold(left, id)).isFalse();
            assertThat(records.find(left, key).orElseThrow().metadata()).isNull();
            assertThat(records.inWorkspace(
                            left,
                            () -> jdbc.queryForObject(
                                    "SELECT object_key IS NULL FROM artifact WHERE workspace_id=? AND id=?",
                                    Boolean.class,
                                    left,
                                    id)))
                    .isTrue();
            assertThat(records.publish(right, id, "version2")).isTrue();
            transactions.executeWithoutResult(_ -> {
                owners.ofJob(contributor);
                var selection = store.select(person);
                assertThat(store.export(selection, person)).singleElement().satisfies(row -> {
                    assertThat(row.path("workspace_id").asLong()).isEqualTo(right);
                    assertThat(row.propertyNames())
                            .containsExactlyInAnyOrder("workspace_id", "id", "created_at", "expires_at");
                });
                assertThat(store.erase(selection, person)).isOne();
                assertThat(store.erase(selection, person)).isZero();
                assertThat(store.export(selection, person)).isEmpty();
                assertThat(store.select(person).rows()).isEmpty();
            });
            assertThat(records.find(right, key).orElseThrow().metadata()).isNull();
            assertThat(retiring(left)).containsExactly(expected);
            assertThat(retiring(right))
                    .containsExactly(new ArtifactsRetiring(right, List.of(link), ArtifactsRetiring.Reason.WITHDRAWN));
            events.clear();
            for (long workspace : List.of(left, right)) {
                var address = new ArtifactRecords.Address(workspace, id);
                assertThat(records.due(workspace, 20)).containsExactly(address);
                records.removed(address);
                assertThat(records.due(workspace, 20)).isEmpty();
                assertThat(retiring(workspace)).isEmpty();
            }
            var traceKey = "history-trace:" + expired;
            var traceData = new ArtifactIndex.Metadata(
                    "input", "history-trace", pin, 42, metadata.accounts(), metadata.dependencies(), null);
            assertThat(records.begin(left, traceKey, trace, expiry, traceData)).isTrue();
            assertThat(records.publish(left, trace, "retained")).isTrue();
            var expiredKey = "history:" + expired;
            assertThat(records.begin(left, expiredKey, expired, expiry, metadata))
                    .isTrue();
            assertThat(records.publish(left, expired, "old")).isTrue();
            transactions.executeWithoutResult(_ -> {
                owners.ofWorkspaceJob(left);
                jdbc.update("""
                        UPDATE artifact SET created_at=now()-interval '2 days',expires_at=now()-interval '1 day'
                        WHERE workspace_id=? AND id=?
                        """, left, expired);
            });
            var address = new ArtifactRecords.Address(left, expired);
            var expiredLink = new ArtifactsRetiring.Link(review, expired, true);
            assertThat(records.due(left, 20)).containsExactly(address);
            assertThat(records.due(left, 20)).containsExactly(address);
            records.removed(address);
            assertThat(records.find(left, expiredKey).orElseThrow().metadata()).isNull();
            assertThat(records.hold(left, trace)).isTrue();
            assertThat(retiring(left))
                    .containsExactly(
                            new ArtifactsRetiring(left, List.of(expiredLink), ArtifactsRetiring.Reason.EXPIRED));
            events.clear();
            transactions.executeWithoutResult(_ -> {
                owners.ofJob(outsider);
                erasure.erased(new SourceErased(left, "origin/item"));
            });
            assertThat(retiring(left)).isEmpty();
            transactions.executeWithoutResult(_ -> {
                owners.ofJob(contributor);
                assertThat(store.select(person).rows()).hasSize(2);
                erasure.erased(new SourceErased(left, "origin/item"));
                assertThat(store.select(person).rows()).isEmpty();
            });
            assertThat(retiring(left))
                    .containsExactly(
                            new ArtifactsRetiring(left, List.of(expiredLink), ArtifactsRetiring.Reason.WITHDRAWN));
            assertThat(records.find(left, traceKey).orElseThrow().metadata()).isNull();
            var traceAddress = new ArtifactRecords.Address(left, trace);
            assertThat(records.due(left, 20)).containsExactly(traceAddress);
            records.removed(traceAddress);
            assertThat(records.due(left, 20)).isEmpty();
        } finally {
            jdbc.update("DELETE FROM account WHERE id IN (?,?,?)", owner, contributor, outsider);
            for (long workspace : List.of(left, right)) {
                transactions.executeWithoutResult(_ -> {
                    owners.ofWorkspaceJob(workspace);
                    jdbc.update(
                            "DELETE FROM artifact WHERE workspace_id=? AND id IN (?,?,?)",
                            workspace,
                            id,
                            expired,
                            trace);
                });
                jdbc.update("DELETE FROM workspace WHERE id=? AND slug=?", workspace, "proof-" + workspace);
            }
        }
    }

    @Test
    void shouldProveOnlyACopyThatStillNamesItsSourcesAndNoneOfTheItems() {
        long workspace = positiveId();
        long reader = positiveId();
        long issue = positiveId();
        long change = positiveId();
        String slug = "proof-" + workspace;
        UUID linked = UUID.randomUUID();
        UUID alone = UUID.randomUUID();
        UUID withdrawn = UUID.randomUUID();
        var copies = Set.of(linked, alone, withdrawn, UUID.randomUUID());
        try {
            jdbc.update("""
                    INSERT INTO workspace(id,account_login,account_type,display_name,slug,status)
                    VALUES (?,?,'ORG',?,?,'ACTIVE')
                    """, workspace, slug, slug, slug);
            jdbc.update("INSERT INTO account(id,display_name) VALUES (?,'Reader')", reader);
            copy(
                    workspace,
                    linked,
                    SourceDependencies.item(workspace, change),
                    SourceDependencies.item(workspace, issue));
            copy(workspace, alone, SourceDependencies.item(workspace, change));
            copy(workspace, withdrawn, "withdrawn");
            transactions.executeWithoutResult(_ -> erasure.erased(new SourceErased(workspace, "withdrawn")));

            // A reader's request is bound to the account of the reader.
            transactions.executeWithoutResult(_ -> {
                owners.ofJob(reader);
                assertThat(records.without(workspace, copies, List.of(issue))).containsExactly(alone);
            });
            assertThat(records.without(workspace, copies, List.of(change))).isEmpty();
            assertThat(records.without(positiveId(), copies, List.of(issue))).isEmpty();
        } finally {
            jdbc.update("DELETE FROM account WHERE id=?", reader);
            transactions.executeWithoutResult(_ -> {
                owners.ofWorkspaceJob(workspace);
                jdbc.update("DELETE FROM artifact WHERE workspace_id=?", workspace);
            });
            jdbc.update("DELETE FROM workspace WHERE id=? AND slug=?", workspace, slug);
        }
    }

    @Test
    void retainUntilOneDayAfterLastReferenceAndPermitFreshCapture() {
        long workspace = positiveId();
        String slug = "proof-" + workspace;
        UUID object = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        var address =
                JsonNodeFactory.instance.objectNode().put("connectionId", 2).put("identity", "note-v1");
        address.putObject("address").put("item", "3").put("version", "v1").put("member", "docs/@author/README");
        var metadata = new ArtifactIndex.Metadata("input", "part", address, 42, List.of(), List.of("source"), null);
        try {
            jdbc.update("""
                    INSERT INTO workspace(id,account_login,account_type,display_name,slug,status)
                    VALUES (?,?,'ORG',?,?,'ACTIVE')
                    """, workspace, slug, slug, slug);
            assertThat(records.begin(workspace, "request", object, null, metadata))
                    .isTrue();
            assertThat(records.publish(workspace, object, "version")).isTrue();
            var after = new UUID(0, 0);
            assertThat(records.page(workspace, after, new String[] {"source"}, true))
                    .singleElement()
                    .satisfies(copy -> assertThat(copy.row().id()).isEqualTo(object));
            assertThat(records.page(workspace, after, new String[] {"source"}, false))
                    .isEmpty();
            assertThat(records.page(workspace, after, new String[] {"someone-else"}, true))
                    .isEmpty();
            assertThat(records.page(workspace, after, new String[] {"someone-else"}, false))
                    .hasSize(1);
            assertThat(records.version(workspace, "note-v1")).isEmpty();
            var interrupted = UUID.randomUUID();
            records.recordRead(workspace, object, "SAVING", interrupted, "interrupted", address, null);
            assertThat(records.version(workspace, "note-v1")).isEmpty();
            records.releaseAbandonedCases(workspace, 20);
            assertThat(records.reads(workspace, "interrupted")).isEmpty();
            assertThatThrownBy(() -> records.commitCase(workspace, interrupted)).isInstanceOf(SecurityException.class);
            records.recordRead(workspace, object, "SAVING", owner, "CASE", address, null);
            transactions.executeWithoutResult(status -> {
                records.commitCase(workspace, owner);
                status.setRollbackOnly();
            });
            assertThat(records.opened(workspace, "CASE", owner)).isEmpty();
            records.commitCase(workspace, owner);
            records.releaseAbandonedCases(workspace, 20);
            assertThat(records.opened(workspace, "CASE", owner)).containsExactly(object);
            records.recordRead(workspace, object, "TRACE", owner, "TRACE", address, null);
            for (String kind : List.of("TRACE", "CASE")) {
                assertThat(records.version(workspace, "note-v1")).contains(object);
                assertThat(records.reads(workspace, kind))
                        .singleElement()
                        .satisfies(
                                row -> assertThat(row.path("object").asString()).isEqualTo(object.toString()));
            }
            assertThat(records.page(workspace, after, new String[] {"other"}, false))
                    .singleElement()
                    .satisfies(copy -> assertThat(copy.members()).containsExactly("docs/@author/README"));
            assertThat(records.opened(workspace, "TRACE", owner)).containsExactly(object);
            assertThat(records.opened(workspace, "TRACE", UUID.randomUUID())).isEmpty();
            assertThat(records.projections(workspace, Set.of(object)))
                    .singleElement()
                    .satisfies(input -> {
                        assertThat(input.path("identity").asString()).isEqualTo("note-v1");
                        assertThat(input.path("address")).isEqualTo(address.path("address"));
                        assertThat(input.path("connectionId").asLong()).isEqualTo(2);
                    });
            var changed = address.deepCopy();
            var revised = changed.putObject("address")
                    .put("item", "3")
                    .put("version", "v2")
                    .put("member", "docs/@author/README");
            var second = UUID.randomUUID();
            assertThat(records.begin(workspace, "other", second, null, metadata))
                    .isTrue();
            assertThat(records.publish(workspace, second, "second")).isTrue();
            // Both callers can observe an empty history. The second commit cannot choose another revision.
            assertThatThrownBy(() -> records.recordRead(workspace, second, "TRACE", owner, "TRACE", changed, null))
                    .isInstanceOf(SecurityException.class);
            assertThat(records.previous(workspace, "TRACE", revised)
                            .orElseThrow()
                            .path("object")
                            .asString())
                    .isEqualTo(object.toString());
            assertThat(records.previous(workspace, "TRACE", revised.deepCopy().put("member", "other")))
                    .isEmpty();
            records.recordRead(workspace, object, "TRACE", owner, "TRACE", address, null);
            records.release(workspace, "TRACE", owner);
            assertThat(records.reads(workspace, "TRACE")).isEmpty();
            assertThat(records.reads(workspace, "CASE")).hasSize(1);
            assertThat(records.find(workspace, "request").orElseThrow().retained())
                    .isTrue();
            records.release(workspace, "CASE", owner);
            assertThat(records.find(workspace, "request").orElseThrow().retained())
                    .isFalse();
            assertThat(records.projections(workspace, Set.of(object))).isEmpty();
            assertThat(records.version(workspace, "note-v1")).isEmpty();
            assertThat(records.due(workspace, 10)).isEmpty();
            records.inWorkspace(
                    workspace,
                    () -> jdbc.update(
                            "UPDATE artifact SET unreferenced_at=unreferenced_at-interval '25 hours' WHERE workspace_id=? AND id=?",
                            workspace,
                            object));
            assertThat(records.due(workspace, 10)).containsExactly(new ArtifactRecords.Address(workspace, object));
            assertThat(records.hold(workspace, object)).isFalse();
            assertThat(records.begin(workspace, "request", UUID.randomUUID(), null, metadata))
                    .isTrue();
        } finally {
            records.inWorkspace(workspace, () -> jdbc.update("DELETE FROM artifact WHERE workspace_id=?", workspace));
            jdbc.update("DELETE FROM workspace WHERE id=? AND slug=?", workspace, slug);
        }
    }

    @Test
    @UnboundEntryPoint
    void traceExpiryKeepsTheVerifiedReceiptsOfTheCheckAndTheInputsOfTheFinding(
            @Autowired ReviewIntegrationData data,
            @Autowired ReviewAdmissionData admissions,
            @Autowired PersonDataCopyFence fence,
            @Autowired FixtureSql fixture) {
        record Accepted(long workspace, UUID review, UUID check) {}
        var accepted = fixture.first().bind().call(() -> {
            var scenario = data.scenario();
            var pending = admissions.pending(
                    scenario, Instant.now(), scenario.account().getId());
            admissions.running(pending);
            var check = admissions
                    .admit(pending, admissions.candidate(pending, CheckOutcome.NOT_MET))
                    .getFirst();
            return new Accepted(scenario.workspace().getId(), pending.review().getId(), check);
        });
        long workspace = accepted.workspace();
        var check = accepted.check();
        var finding = records.inWorkspace(
                workspace,
                () -> Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT id FROM finding WHERE workspace_id=? AND check_id=?", UUID.class, workspace, check)));
        var review = accepted.review();
        var turn = UUID.randomUUID();
        var store = new InMemoryEvidenceObjects();
        var manifest = retained(workspace, store, review, "manifest");
        var cited = retained(workspace, store, review, "cited");
        var unused = retained(workspace, store, review, "unused");
        var receipt = retained(workspace, store, review, "receipt");
        // An edit can cancel a turn while its first provider request is in flight.
        records.endTrace(workspace, turn);
        var conversation = retained(workspace, store, turn, "turn");
        assertThatThrownBy(() -> records.keepFinding(workspace, review, manifest, finding, Set.of(conversation)))
                .isInstanceOf(SecurityException.class);
        records.keepFinding(workspace, review, manifest, finding, Set.of(cited));
        assertThatThrownBy(() -> records.keepCheck(workspace, review, check, Set.of(conversation)))
                .isInstanceOf(SecurityException.class);
        records.keepCheck(workspace, review, check, Set.of(receipt));
        records.endTrace(workspace, review);
        var spaces = mock(Workspaces.class);
        when(spaces.allIds()).thenReturn(List.of(workspace));
        var expiry = new ArtifactExpiry(
                records,
                store,
                _ -> mock(CleanupRuns.Cleanup.class),
                fence,
                spaces,
                Clock.systemUTC(),
                new Retention(24, 90));
        expiry.sweep();
        assertThat(records.opened(workspace, "TRACE", review)).containsExactlyInAnyOrder(cited, unused, receipt);
        records.inWorkspace(
                workspace,
                () -> jdbc.update(
                        "UPDATE artifact_trace SET ended_at=now()-interval '91 days' WHERE workspace_id=? AND owner_id IN (?,?)",
                        workspace,
                        review,
                        turn));
        records.endTrace(workspace, review);
        expiry.sweep();
        assertThat(records.opened(workspace, "TRACE", review)).isEmpty();
        assertThat(records.opened(workspace, "TRACE", turn)).isEmpty();
        assertThat(records.inWorkspace(
                        workspace,
                        () -> jdbc.queryForObject(
                                "SELECT count(*) FROM artifact_trace WHERE workspace_id=? AND owner_id IN (?,?)",
                                Long.class,
                                workspace,
                                review,
                                turn)))
                .isZero();
        assertThat(records.opened(workspace, "FINDING", finding)).containsExactly(cited);
        assertThat(store.recover(workspace, unused)).isPresent();
        afterGracePeriod(workspace);
        expiry.sweep();
        assertThat(store.recover(workspace, unused)).isEmpty();
        assertThat(records.opened(workspace, "CHECK", check)).containsExactly(receipt);
        assertThat(store.recover(workspace, receipt)).isPresent();
        assertThat(store.recover(workspace, conversation)).isEmpty();
        assertThat(store.recover(workspace, manifest)).isPresent();
        assertThat(store.recover(workspace, cited)).isPresent();
        assertThat(records.hold(workspace, cited)).isTrue();

        var following = UUID.randomUUID();
        var reference = JsonNodeFactory.instance.objectNode();
        reference.putObject("address").put("item", "3").put("part", "cited").put("version", "v1");
        records.recordRead(workspace, cited, "TRACE", following, "follow-up", reference, null);
        // The check restricts deletion of its Review. Its removal cascades to the Finding.
        assertThat(records.inWorkspace(workspace, () -> {
                    assertThat(jdbc.update("DELETE FROM review_check WHERE workspace_id=? AND id=?", workspace, check))
                            .isOne();
                    return jdbc.update("DELETE FROM review WHERE workspace_id=? AND id=?", workspace, review);
                }))
                .isOne();
        assertThat(records.opened(workspace, "FINDING", finding)).isEmpty();
        assertThat(records.opened(workspace, "CHECK", check)).isEmpty();
        assertThat(records.opened(workspace, "TRACE", following)).containsExactly(cited);
        afterGracePeriod(workspace);
        expiry.sweep();
        assertThat(store.recover(workspace, manifest)).isEmpty();
        assertThat(store.recover(workspace, cited)).isPresent();

        records.release(workspace, "TRACE", following);
        afterGracePeriod(workspace);
        expiry.sweep();
        assertThat(store.recover(workspace, cited)).isEmpty();
        assertThat(store.recover(workspace, receipt)).isEmpty();
    }

    private void afterGracePeriod(long workspace) {
        records.inWorkspace(
                workspace,
                () -> jdbc.update(
                        "UPDATE artifact SET unreferenced_at=now()-interval '25 hours' WHERE workspace_id=? AND unreferenced_at IS NOT NULL",
                        workspace));
    }

    private UUID retained(long workspace, InMemoryEvidenceObjects store, UUID cause, String name) {
        var id = UUID.randomUUID();
        var address = JsonNodeFactory.instance.objectNode();
        var metadata = new ArtifactIndex.Metadata("input", name, address, 1, List.of(), List.of("source"), null);
        assertThat(records.begin(workspace, id.toString(), id, null, metadata)).isTrue();
        assertThat(records.publish(workspace, id, store.put(workspace, id, new byte[1])))
                .isTrue();
        if (name.equals("manifest")) records.retainCapture(workspace, id, "TRACE", cause, name);
        else {
            address.putObject("address").put("item", "3").put("part", name).put("version", "v1");
            records.recordRead(workspace, id, "TRACE", cause, name, address, null);
        }
        return id;
    }

    private void copy(long workspace, UUID id, String... sources) {
        var pin = JsonNodeFactory.instance.objectNode().put("revision", "private");
        var metadata = new ArtifactIndex.Metadata("input", "authority", pin, 42, List.of(), List.of(sources), null);
        assertThat(records.begin(workspace, id.toString(), id, Instant.now().plusSeconds(1200), metadata))
                .isTrue();
        assertThat(records.publish(workspace, id, "version")).isTrue();
    }

    private static long positiveId() {
        return UUID.randomUUID().getLeastSignificantBits() & Long.MAX_VALUE;
    }
}

package de.tum.cit.aet.hephaestus.work.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.work.evidence.ArtifactsRetiring;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.work.evidence.pin.adapter.ArtifactErasure;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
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
            assertThat(jdbc.queryForObject("SELECT count(*) FROM artifact WHERE id=?", Long.class, id))
                    .isZero();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM artifact_dependency WHERE artifact_id=?", Long.class, id))
                    .isZero();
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
        address.putObject("address").put("item", "3").put("version", "v1");
        address.putArray("targets").add("4/7");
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
            for (String kind : List.of("TRACE", "CASE")) {
                records.recordRead(workspace, object, kind, owner, kind, address, null);
                assertThat(records.version(workspace, "note-v1")).contains(object);
                assertThat(records.reads(workspace, kind))
                        .singleElement()
                        .satisfies(
                                row -> assertThat(row.path("object").asString()).isEqualTo(object.toString()));
            }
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
            var revised = changed.putObject("address").put("item", "3").put("version", "v2");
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
            assertThat(records.referring(workspace, "4/7")).hasSize(1);
            assertThat(records.referring(workspace, "2/7")).isEmpty();
            records.release(workspace, "TRACE", owner);
            assertThat(records.reads(workspace, "TRACE")).isEmpty();
            assertThat(records.reads(workspace, "CASE")).hasSize(1);
            assertThat(records.inWorkspace(
                            workspace,
                            () -> jdbc.queryForObject(
                                    "SELECT unreferenced_at IS NULL FROM artifact WHERE workspace_id=? AND id=?",
                                    Boolean.class,
                                    workspace,
                                    object)))
                    .isTrue();
            records.release(workspace, "CASE", owner);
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

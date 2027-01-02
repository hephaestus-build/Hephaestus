package de.tum.cit.aet.hephaestus.context.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.context.evidence.PersonWorkErased;
import de.tum.cit.aet.hephaestus.context.evidence.SessionLooksPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TellsReaders;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

@ExtendWith(RealAuthIntegrationTest.FirstOrganization.class)
class SessionLooksIntegrationTest extends BaseIntegrationTest {
    private static final Instant FIRST = Instant.parse("2026-11-02T08:00:00Z");
    private static final Instant LATER = Instant.parse("2026-11-20T08:00:00Z");

    @Autowired
    private SessionLooksPersonDataCatalog catalog;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private SharedEventRecorder events;

    private final long account = positiveId();

    @Autowired
    private ArtifactRecords records;

    private final PersonScope person = new PersonScope(account, List.of(), List.of());
    private long worked;
    private long other;
    private long workedLater;
    private long workedFirst;

    @BeforeEach
    void seed() {
        jdbc.update("INSERT INTO account(id,display_name) VALUES (?,'Reader')", account);
        worked = workspace();
        other = workspace();
        workedLater = copy(worked, account, LATER);
        workedFirst = copy(worked, account, FIRST);
        copy(other, positiveId(), FIRST);
        for (long workspace : List.of(worked, other))
            transactions.executeWithoutResult(_ -> {
                owners.ofWorkspaceJob(workspace);
                jdbc.update("INSERT INTO session(address,workspace_id) VALUES (?,?)", "shared:" + workspace, workspace);
            });
    }

    @AfterEach
    void removeReader() {
        jdbc.update("DELETE FROM account WHERE id=?", account);
    }

    @Test
    void shouldMarkTheSessionsOfAWorkspaceOfThePersonAlsoWhenTheErasureStops() {
        var selected = asPerson(store -> store.select(person));
        assertThat(selected.rows())
                .containsExactlyInAnyOrder(
                        new PersonDataSelection.RowKey(Map.of(
                                "workspace_id", Long.toString(worked),
                                "since", FIRST.toString(),
                                "looked", Looked.item(workedFirst))),
                        new PersonDataSelection.RowKey(Map.of(
                                "workspace_id", Long.toString(worked),
                                "since", FIRST.toString(),
                                "looked", Looked.item(workedLater))));

        transactions.executeWithoutResult(status -> {
            owners.ofJob(account);
            ((TellsReaders) store()).admitErasure(selected, person);
            status.setRollbackOnly();
        });

        assertThat(announced(worked)).containsExactly(FIRST);
        assertThat(announced(other)).isEmpty();
        assertThat(marked(worked)).isEqualTo(FIRST);
        assertThat(marked(other)).isNull();
    }

    /** The steps before this one erase the work, and only the frozen selection still has the time. */
    @Test
    void shouldTellTheSessionsTheFrozenTimeAfterTheWorkIsErased() {
        var frozen = asPerson(store -> store.select(person));
        transactions.executeWithoutResult(_ -> {
            owners.ofWorkspaceJob(worked);
            jdbc.update("DELETE FROM artifact WHERE workspace_id=?", worked);
        });
        assertThat(asPerson(store -> store.select(person)).rows()).isEmpty();

        transactions.executeWithoutResult(status -> {
            owners.ofJob(account);
            assertThat(store().erase(frozen, person)).isZero();
            assertThat(store().left(person).rows()).isEmpty();
            status.setRollbackOnly();
        });

        assertThat(announced(worked)).containsExactly(FIRST);
    }

    /** The database opens a handed-in version only to its account, also within a workspace that the step names. */
    @Test
    void shouldSelectTheSessionsThatCanHoldAVersionThatThePersonHandedIn() {
        long board = handedIn(other, account, FIRST);
        handedIn(other, positiveId(), FIRST);

        assertThat(asPerson(store -> store.select(person)).rows())
                .filteredOn(row -> row.equals(new PersonDataSelection.RowKey(Map.of(
                        "workspace_id", Long.toString(other),
                        "since", FIRST.toString(),
                        "looked", Looked.item(board)))))
                .hasSize(1);
    }

    private <T> T asPerson(Function<PersonDataCatalog.Store, T> read) {
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofJob(account);
            return read.apply(store());
        }));
    }

    private PersonDataCatalog.Store store() {
        return catalog.contributors().getFirst();
    }

    private List<Instant> announced(long workspace) {
        return events.of(PersonWorkErased.class, PersonWorkErased::workspaceId, workspace).stream()
                .map(PersonWorkErased::since)
                .toList();
    }

    private @Nullable Instant marked(long workspace) {
        return transactions.execute(_ -> {
            owners.ofWorkspaceJob(workspace);
            var from = jdbc.queryForObject(
                    "SELECT copies_gone_from FROM session WHERE workspace_id=?", OffsetDateTime.class, workspace);
            return from == null ? null : from.toInstant();
        });
    }

    private long workspace() {
        long id = positiveId();
        jdbc.update("""
                INSERT INTO workspace(id,account_login,account_type,display_name,slug,status) VALUES (?,?,'ORG',?,?,'ACTIVE')
                """, id, "looks-" + id, "Looks", "looks-" + id);
        return id;
    }

    /** An artifact of the reader that rests on this item. Returns the item's id. */
    private long copy(long workspace, long reader, Instant created) {
        var id = UUID.randomUUID();
        long item = positiveId();
        var metadata = new ArtifactIndex.Metadata(
                "input", "part", JsonNodeFactory.instance.objectNode(), 1, List.of(reader), List.of("origin"), null);
        assertThat(records.begin(workspace, id.toString(), id, null, metadata)).isTrue();
        records.inWorkspace(
                workspace,
                () -> jdbc.update(
                        "UPDATE artifact SET created_at=? WHERE workspace_id=? AND id=?",
                        created.atOffset(ZoneOffset.UTC),
                        workspace,
                        id));
        records.inWorkspace(workspace, () -> jdbc.update("""
                INSERT INTO artifact_reference(workspace_id,artifact_id,owner_kind,owner_id,authority,read_at,address)
                VALUES (?,?,'CASE',?,'test',now(),jsonb_build_object('address',jsonb_build_object('item',?)))
                """, workspace, id, UUID.randomUUID(), Long.toString(item)));
        return item;
    }

    /** One version of a board that this account handed in. Returns the board's item. */
    private static long handedIn(long workspace, long reader, Instant captured) {
        long board = BoardRows.board(workspace);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                INSERT INTO captured_version(id,workspace_id,account_id,work_id,sequence_number,request_key,content,
                    content_sha256,normalizer_id,normalizer_version,extent,captured_at,expires_at)
                VALUES (gen_random_uuid(),?,?,?,1,gen_random_uuid(),'board'::bytea,
                    encode(sha256('board'::bytea),'hex'),'test',1,'WHOLE_PAGE',?,now() + interval '30 days')
                """, workspace, reader, board, captured.atOffset(ZoneOffset.UTC));
        return Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO item(workspace_id,kind,submission_id) VALUES (?,'figma.board',?) RETURNING id",
                Long.class,
                workspace,
                board));
    }

    private static long positiveId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }
}

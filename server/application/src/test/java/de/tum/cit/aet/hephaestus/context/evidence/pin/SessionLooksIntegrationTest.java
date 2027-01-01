package de.tum.cit.aet.hephaestus.context.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.TellsReaders;
import de.tum.cit.aet.hephaestus.context.evidence.PersonWorkErased;
import de.tum.cit.aet.hephaestus.context.evidence.pin.adapter.SessionLooksPersonDataCatalog;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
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

    @BeforeEach
    void seed() {
        jdbc.update("INSERT INTO account(id,display_name) VALUES (?,'Reader')", account);
        worked = workspace();
        other = workspace();
        copy(worked, account, LATER);
        copy(worked, account, FIRST);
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
                .containsExactly(new PersonDataSelection.RowKey(
                        Map.of("workspace_id", Long.toString(worked), "since", FIRST.toString())));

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

    private <T> T asPerson(Function<PersonDataCatalog.Store, T> read) {
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofJob(account);
            return read.apply(store());
        }));
    }

    private PersonDataCatalog.Store store() {
        return (PersonDataCatalog.Store) catalog.contributors().getFirst();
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

    private void copy(long workspace, long reader, Instant created) {
        var id = UUID.randomUUID();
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
    }

    private static long positiveId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }
}

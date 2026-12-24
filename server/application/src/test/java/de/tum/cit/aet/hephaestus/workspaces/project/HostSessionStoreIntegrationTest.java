package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataStoreReceipt;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.workspaces.project.adapter.HostPairingPersonDataCatalog;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * What the database and the person-data stores hold of an editor host's sessions and pairing requests (ADR 0175 rules
 * 6 and 8): the schema after the change, the export, and the erasure. Case table E3 to E5, F1 and F3, and D11.
 */
class HostSessionStoreIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private HostPairingPersonDataCatalog pairingCatalog;

    @Autowired
    private List<PersonDataCatalog> catalogs;

    @Autowired
    private ApplicationContext beans;

    /** The stores of the sessions and pairings of a person, and the account. */
    private PersonDataService personData;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private long student;
    private long classmate;

    @BeforeEach
    void setUp() {
        personData = TestErasure.of(beans)
                .only("issued_jwt", "client_session", "host_pairing", "account")
                .firstLook(Duration.ZERO)
                .build();
        databaseTestUtils.cleanDatabase();
        student = account();
        classmate = account();
    }

    // F1
    @Test
    void shouldHoldNoHostGrantAndTheClientSessionColumnsOfTheNewShape() {
        assertThat(columns("host_grant")).isEmpty();
        assertThat(columns("host_pairing"))
                .contains("client_kind", "device_label", "approved_account_id")
                .doesNotContain("team_id", "workspace_id", "host_kind");
        assertThat(columns("client_session")).contains("device_label");
    }

    // F3: no trigger ends a pairing when a team membership ends, and an erased account takes its approved pairings
    @Test
    void shouldKeepAnApprovedPairingWhenATeamMembershipEndsAndDeleteItWhenTheAccountIsErased() {
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM pg_trigger WHERE tgname = 'project_team_member_end_host_pairings'",
                        Long.class))
                .isZero();
        UUID pairing = approvedPairing(student);

        ErasureFixtures.eraseAccount(personData, student);

        assertThat(count("SELECT count(*) FROM host_pairing WHERE id = ?", pairing))
                .isZero();
    }

    // E3: the export lists the session with its kind and label and the approved pairing, without any hash or secret
    @Test
    void shouldExportTheHostSessionWithItsLabelAndTheApprovedPairingWithoutSecrets() {
        UUID session = session(student, "Ada's Figma");
        UUID pairing = approvedPairing(student);
        session(classmate, "Not mine");
        approvedPairing(classmate);

        var sessions = export(store("client_session"), student);
        var pairings = export(pairingStore(), student);

        assertThat(sessions).singleElement().satisfies(record -> {
            assertThat(record.path("id").asString()).isEqualTo(session.toString());
            assertThat(record.path("client_kind").asString()).isEqualTo("FIGMA_PLUGIN");
            assertThat(record.path("device_label").asString()).isEqualTo("Ada's Figma");
            record.propertyNames().forEach(name -> assertThat(name).doesNotContain("hash", "token", "secret"));
        });
        assertThat(pairings).singleElement().satisfies(record -> {
            assertThat(record.path("id").asString()).isEqualTo(pairing.toString());
            assertThat(record.path("client_kind").asString()).isEqualTo("FIGMA_PLUGIN");
            assertThat(record.has("code_hash")).isFalse();
            assertThat(record.has("code_challenge")).isFalse();
        });
    }

    // E4: an erasure deletes the session with its tokens and the approved pairing, and counts them
    @Test
    void shouldEraseTheHostSessionItsTokensAndTheApprovedPairingAndLeaveOthersAlone() {
        UUID session = session(student, "Ada's Figma");
        token(student, session);
        UUID pairing = approvedPairing(student);
        UUID others = session(classmate, "Not mine");
        UUID othersPairing = approvedPairing(classmate);
        UUID pending = pendingPairing();

        UUID request = eraseThroughARequest(student);

        var completed = personData.get(request).request();
        assertThat(completed.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        var counts = PersonDataStoreReceipt.counts(mapper, completed.getCompletedJson());
        assertThat(counts).containsEntry("client_session", 1L).containsEntry("host_pairing", 1L);
        assertThat(count("SELECT count(*) FROM client_session WHERE id = ?", session))
                .isZero();
        assertThat(count("SELECT count(*) FROM issued_jwt WHERE session_id = ?", session))
                .isZero();
        assertThat(count("SELECT count(*) FROM host_pairing WHERE id = ?", pairing))
                .isZero();
        assertThat(count("SELECT count(*) FROM client_session WHERE id = ?", others))
                .isOne();
        assertThat(count("SELECT count(*) FROM host_pairing WHERE id IN (?, ?)", othersPairing, pending))
                .isEqualTo(2);
    }

    // E5: the pairing store selects and changes nothing for another person or a person without an account
    @Test
    void shouldSelectAndChangeNothingOfThePairingStoreForAnotherPersonOrNoAccount() {
        UUID pairing = approvedPairing(student);
        UUID pending = pendingPairing();
        var store = pairingStore();

        for (PersonScope other : new PersonScope[] {scope(classmate), new PersonScope(null, List.of(), List.of())}) {
            var selected = store.select(other);
            assertThat(selected.rows()).isEmpty();
            assertThat(erase(store, selected, other)).isZero();
        }
        assertThat(count("SELECT count(*) FROM host_pairing WHERE id IN (?, ?)", pairing, pending))
                .isEqualTo(2);
    }

    private UUID eraseThroughARequest(long subject) {
        var administrator = AccountFixtures.withStatus("Operator", Account.Status.ACTIVE);
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var preview = personData.preview(administratorId, subject, List.of());
        UUID id = preview.request().getId();
        personData.requestErasure(id, administratorId, true, false);
        ErasureFixtures.run(personData, id);
        return id;
    }

    private PersonDataContributor pairingStore() {
        return pairingCatalog.contributors().stream()
                .filter(store -> store.store().equals("host_pairing"))
                .findFirst()
                .orElseThrow();
    }

    private PersonDataContributor store(String name) {
        return catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(store -> store.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private List<JsonNode> export(PersonDataContributor store, long account) {
        return store.export(store.select(scope(account)), scope(account));
    }

    private long erase(PersonDataContributor store, PersonDataSelection selection, PersonScope scope) {
        return Objects.requireNonNull(transactions.execute(status -> store.erase(selection, scope)));
    }

    private static PersonScope scope(long account) {
        return new PersonScope(account, List.of(), List.of());
    }

    private long account() {
        return Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
    }

    private List<String> columns(String table) {
        return jdbc
                .queryForList(
                        "SELECT column_name FROM information_schema.columns WHERE table_name = ?", String.class, table)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private UUID session(long account, String label) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update(
                "INSERT INTO client_session(id, account_id, client_kind, client_id, device_label, session_expires_at,"
                        + " auth_time, created_at) VALUES (?, ?, 'FIGMA_PLUGIN', 'FIGMA_PLUGIN', ?, ?, ?, ?)",
                id,
                account,
                label,
                Timestamp.from(now.plusSeconds(3600)),
                Timestamp.from(now),
                Timestamp.from(now));
        return id;
    }

    private void token(long account, UUID session) {
        Instant now = Instant.now();
        jdbc.update(
                "INSERT INTO issued_jwt(jti, account_id, issued_at, expires_at, session_id, refresh_token_hash)"
                        + " VALUES (?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(),
                account,
                Timestamp.from(now),
                Timestamp.from(now.plusSeconds(3600)),
                session,
                hash());
    }

    private UUID approvedPairing(long account) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO host_pairing(id, code_hash, code_choices, code_challenge, client_kind, device_label,"
                        + " status, approved_account_id, created_at, expires_at) VALUES (?, ?, ?, 'challenge',"
                        + " 'FIGMA_PLUGIN', 'Ada''s Figma', 'APPROVED', ?, now(), now() + interval '5 minutes')",
                id,
                hash(),
                "BCDFGHJK,LMNPQRST,VWXZBCDF",
                account);
        return id;
    }

    private UUID pendingPairing() {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO host_pairing(id, code_hash, code_choices, code_challenge, client_kind, device_label,"
                        + " status, created_at, expires_at) VALUES (?, ?, ?, 'challenge', 'FIGMA_PLUGIN', 'Ada',"
                        + " 'PENDING', now(), now() + interval '5 minutes')",
                id,
                hash(),
                "BCDFGHJK,LMNPQRST,VWXZBCDF");
        return id;
    }

    private static String hash() {
        return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
    }

    private long count(String sql, Object... arguments) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, arguments));
    }
}

package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.delivery.silentmode.SilentModeService;
import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The erasure of the admin who changed silent mode clears their name and their reason. The state stays. */
class SilentModePersonErasureIntegrationTest extends BaseIntegrationTest {
    private static final String STORE = "silent_mode";

    @Autowired
    private PersonDataService personData;

    @Autowired
    private PersonDataRequestRepository requests;

    @Autowired
    private SilentModeService silentMode;

    @Autowired
    private List<DataOwner> owners;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    /**
     * The previous release froze the request, with the store in the instance settings, and selected its rows for the last
     * time. Then the upgrade runs. An earlier request holds receipts of this person, who was its admin.
     */
    @Test
    void shouldFinishAnErasureThatWasOpenDuringTheUpgrade() throws Exception {
        long operator = admin("Erasing admin");
        long person = admin("Admin of silent mode");
        silentMode.turnOn("My own words", person);
        var receipt = new PersonDataStoreReceipt(1, Instant.parse("2026-10-02T12:00:00Z"), person);
        var earlier = new PersonDataRequest();
        earlier.startErasure(null);
        earlier.complete(receipt.completedAt());
        earlier.setCompletedJson(mapper.writeValueAsString(Map.of(STORE, receipt, "identity", receipt)));
        requests.saveAndFlush(earlier);
        UUID id = personData.preview(operator, person, List.of()).request().getId();
        personData.requestErasure(id, operator, true, false);
        String asBefore = "replace(%1$s, '\"" + STORE + "\"', '\"instance_settings\"')";
        PostgreSQLTestContainer.ownerJdbc().execute("""
                ALTER TABLE person_data_request DISABLE TRIGGER trg_person_data_request_reselected_exports;
                UPDATE person_data_request SET selected_again_at = now(), selections_json = %s, counts_json = %s WHERE id = '%s';
                UPDATE person_data_request SET completed_json = %s WHERE id = '%s';
                ALTER TABLE person_data_request ENABLE TRIGGER trg_person_data_request_reselected_exports
                """.formatted(
                        asBefore.formatted("selections_json"),
                        asBefore.formatted("counts_json"),
                        id,
                        asBefore.formatted("completed_json"),
                        earlier.getId()));
        assertThat(mapper.readTree(Objects.requireNonNull(
                                personData.get(id).request().getSelectionsJson()))
                        .path("instance_settings")
                        .path("rows"))
                .hasSize(1);

        PostgreSQLTestContainer.ownerJdbc()
                .execute(PracticeMigrationFixture.statement("-refactor-silent-mode-delivery.xml", 2));
        personData.run(id);

        var request = personData.get(id).request();
        assertThat(request.getState())
                .as("erasure failure: %s", request.getFailureCode())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(PersonDataStoreReceipt.read(mapper, request.getCompletedJson())
                        .get(STORE))
                .isNotNull()
                .satisfies(step -> assertThat(step.count()).isOne());
        var withoutAdmin = new PersonDataStoreReceipt(receipt.count(), receipt.completedAt(), null);
        assertThat(PersonDataStoreReceipt.read(
                        mapper, personData.get(earlier.getId()).request().getCompletedJson()))
                .isEqualTo(Map.of(STORE, withoutAdmin, "identity", withoutAdmin));
        assertThat(jdbc.queryForMap("SELECT engaged, reason, changed_by_account_id FROM silent_mode"))
                .containsEntry("engaged", true)
                .containsEntry("reason", null)
                .containsEntry("changed_by_account_id", null);
    }

    @Test
    void shouldExportAndClearOnlyTheChangeOfTheSelectedAdmin() {
        long operator = admin("Erasing admin");
        long person = admin("Admin of silent mode");
        long next = admin("Next admin");
        silentMode.turnOn("My own words", person);
        UUID id = personData.preview(operator, person, List.of()).request().getId();
        personData.requestErasure(id, operator, true, false);
        assertThat(exported(id)).hasSize(1);
        var changed = silentMode.turnOn("Words of the next admin", next);

        assertThat(exported(id)).isEmpty();

        personData.run(id);

        assertThat(personData.get(id).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(silentMode.current()).isEqualTo(changed);
    }

    /** What the file for this request holds about silent mode now. */
    private JsonNode exported(UUID id) {
        var request = personData.get(id).request();
        var frozen = new DataOwner.Frozen(personData.scope(request), personData.selections(request));
        return owners.stream()
                .filter(owner -> owner.stores().containsKey(STORE))
                .flatMap(owner -> owner.export(frozen).stream())
                .filter(section -> section.name().equals(STORE))
                .findFirst()
                .orElseThrow()
                .value();
    }

    private long admin(String name) {
        var account = new Account(name);
        account.setAppRole(Account.AppRole.APP_ADMIN);
        return Objects.requireNonNull(accounts.saveAndFlush(account).getId());
    }
}

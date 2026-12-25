package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.sql.Timestamp;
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
import tools.jackson.databind.node.ObjectNode;

/**
 * A person-data request names a person's support shares and the shares addressed to them (#5364). Its erasure deletes
 * both with a receipt each, also a share made after the preview, and finishes a request that a release without these
 * stores froze. Another person's share to another recipient stays.
 */
class SupportSharePersonErasureIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String OWN = "support_share";
    private static final String RECEIVED = "support_share_received";

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private TransactionTemplate transactions;

    private PersonDataService personData;
    private long workspace;
    private long person;
    private long other;
    private long recipient;
    private long administrator;

    @BeforeEach
    void setUpAccounts() {
        personData = TestErasure.of(beans).only(OWN, RECEIVED, "account").build();
        var owner = persistUser("support-share-erasure-owner");
        workspace = Objects.requireNonNull(
                createWorkspace("support-share-erasure", "Shares", "share-erasure-org", AccountType.ORG, owner)
                        .getId());
        person = Objects.requireNonNull(persistAccount("Person who shares").getId());
        other = Objects.requireNonNull(persistAccount("Another person").getId());
        recipient =
                Objects.requireNonNull(persistInstanceAdmin("Support reader").getId());
        administrator =
                Objects.requireNonNull(persistInstanceAdmin("Erasing admin").getId());
    }

    /** A share to oneself is the person's own share: one store holds it, so its erasure counts it once. */
    @Test
    void shouldDeleteEveryShareOfThePersonWithAReceiptForEachStoreWhenThePersonIsErased() {
        share(person, recipient);
        share(person, person);
        share(other, person);
        UUID unrelated = share(other, recipient);
        var preview = personData.preview(administrator, person, List.of());
        var counts = mapper.readTree(preview.request().getCountsJson());
        assertThat(counts.path(OWN).asLong()).isEqualTo(2);
        assertThat(counts.path(RECEIVED).asLong()).isOne();
        // Both stores are live: a share after the preview goes too.
        share(person, recipient);
        share(other, person);

        UUID id = erase(preview.request().getId());

        assertThat(shares()).containsExactly(unrelated);
        var receipts =
                PersonDataStoreReceipt.read(mapper, personData.get(id).request().getCompletedJson());
        assertThat(receipts.get(OWN))
                .isNotNull()
                .satisfies(r -> assertThat(r.count()).isEqualTo(3));
        assertThat(receipts.get(RECEIVED))
                .isNotNull()
                .satisfies(r -> assertThat(r.count()).isEqualTo(2));
    }

    @Test
    void shouldFinishTheErasureWhenAReleaseWithoutTheShareStoresFrozeIt() {
        UUID own = share(person, recipient);
        UUID received = share(other, person);
        var preview = personData.preview(administrator, person, List.of());
        UUID id = preview.request().getId();
        var older = mapper.readValue(Objects.requireNonNull(preview.request().getSelectionsJson()), ObjectNode.class);
        older.remove(List.of(OWN, RECEIVED));
        jdbc.update("UPDATE person_data_request SET selections_json=? WHERE id=?", older.toString(), id);

        erase(id);

        assertThat(shares()).doesNotContain(own, received).isEmpty();
    }

    @Test
    void shouldExportOnlyTheIdAndTimesWhenAShareIsAddressedToThePerson() {
        UUID own = share(person, recipient);
        UUID received = share(other, person);
        var preview = personData.preview(administrator, person, List.of());

        JsonNode stores = Objects.requireNonNull(transactions.execute(
                        status -> personData.bundle(preview.request().getId())))
                .path("stores");

        assertThat(stores.path(OWN)).singleElement().satisfies(row -> {
            assertThat(row.path("id").asString()).isEqualTo(own.toString());
            assertThat(row.path("recipient_account_id").asLong()).isEqualTo(recipient);
        });
        assertThat(stores.path(RECEIVED)).singleElement().satisfies(row -> {
            assertThat(row.path("id").asString()).isEqualTo(received.toString());
            assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "created_at", "expires_at");
        });
    }

    private UUID erase(UUID id) {
        personData.requestErasure(id, administrator, true, false);
        ErasureFixtures.run(personData, id);
        var request = personData.get(id).request();
        assertThat(request.getState())
                .as("erasure failure: %s", request.getFailureCode())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        return id;
    }

    private UUID share(long sharer, long reader) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update(
                "INSERT INTO support_share(id,account_id,recipient_account_id,workspace_id,turn_id,created_at,expires_at)"
                        + " VALUES (?,?,?,?,?,?,?)",
                id,
                sharer,
                reader,
                workspace,
                UUID.randomUUID(),
                Timestamp.from(now),
                Timestamp.from(now.plusSeconds(7 * 86400)));
        return id;
    }

    /** The shares of this test's workspace. */
    private List<UUID> shares() {
        return jdbc
                .queryForList(
                        "SELECT id FROM support_share WHERE workspace_id=? ORDER BY created_at", UUID.class, workspace)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }
}

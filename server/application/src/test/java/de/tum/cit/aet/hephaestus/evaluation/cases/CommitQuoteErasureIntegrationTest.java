package de.tum.cit.aet.hephaestus.evaluation.cases;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActorRows;
import de.tum.cit.aet.hephaestus.platform.privacy.AccountDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequestRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** A complete erasure against a saved case of an admin that quotes the person. */
class CommitQuoteErasureIntegrationTest extends BaseIntegrationTest {
    private static final String ADDRESS = "late@example.com";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private PersonDataRequestRepository requests;

    @Autowired
    private AccountDeletion deletion;

    @Autowired
    private PeopleRegistryService people;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    /** No step names this commit, so its message must stay until every quote of it was found. */
    @Test
    void shouldRemoveAQuoteOfACommitThatOnlyTheAddressLinksToThePerson() {
        var host = IdentityProviderFixtures.gitHub(providers);
        long provider = Objects.requireNonNull(host.getId());
        long person = nativeId();
        long account = people.ensureHuman(new PersonIdentity(provider, Long.toString(person), null), "Late writer")
                .requireAccountId();
        transactions.executeWithoutResult(status -> users.upsertUser(
                person,
                provider,
                "late-writer-" + person,
                "Late Writer",
                "",
                "",
                ProviderUser.Type.USER.name(),
                ADDRESS,
                null,
                null));
        var scenario = data.scenario();
        long workspace = Objects.requireNonNull(scenario.workspace().getId());
        var place = StoredWorkFixtures.place(jdbc, host, "team/quoted-" + person, nativeId(), "PRIVATE");
        place.select(workspace, WorkspaceTestFixtures.sourceId(workspace));
        String message = "The first retry hides the real failure.";
        long commit = commit(place.id(), message);
        UUID quote = expectation(scenario, "The author says: " + message);
        UUID other = expectation(scenario, "The second cache never expires here.");

        UUID request = Objects.requireNonNull(transactions.execute(status -> {
            UUID admitted = Objects.requireNonNull(personData.admitAccountErasure(account))
                    .getId();
            deletion.startErasureOnce(account);
            return admitted;
        }));
        personData.run(request);

        assertThat(requests.findById(request).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject(
                        "SELECT text_erased AND message='' FROM git.commit WHERE id=?", Boolean.class, commit))
                .isTrue();
        assertThat(explanation(scenario, quote)).isEqualTo("[erased]");
        assertThat(explanation(scenario, other)).isEqualTo("The second cache never expires here.");
    }

    private long commit(long repository, String message) {
        long id = nativeId();
        new SchemaRowSeeder(jdbc)
                .insert(
                        "git.commit",
                        Map.of(
                                "id",
                                id,
                                "sha",
                                "%040x".formatted(id),
                                "repository_id",
                                repository,
                                "message",
                                message));
        new GitActorRows(jdbc).add(id, "AUTHOR", null, "Another name", ADDRESS);
        return id;
    }

    /** What an admin writes about the work of somebody in a saved case. */
    private UUID expectation(Scenario scenario, String why) {
        return OrganizationJobs.workspace(
                        Objects.requireNonNull(scenario.workspace().getId()))
                .call(() -> savedExpectation(scenario, why));
    }

    private UUID savedExpectation(Scenario scenario, String why) {
        UUID saved = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO evaluation_case(id,workspace_id,account_id,item_id,item_version,captured_at,dependencies)
                VALUES(?,?,?,?,'version',now(),
                  jsonb_build_object('practiceId',?,'kind','github.pull_request','identities','[]'::jsonb,
                    'repositories','[]'::jsonb,'roles','[]'::jsonb,'writers','[]'::jsonb))
                """,
                saved,
                scenario.workspace().getId(),
                scenario.account().getId(),
                scenario.item().getId(),
                scenario.practice().id());
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO case_expectation(id,workspace_id,case_id,practice_id,decided_at_version_id,expected,why,
                  proven_by,revision,changed_at)
                SELECT ?,workspace_id,?,id,current_version_id,'MET',?,'work',1,now() FROM learning_entry WHERE id=?
                """, id, saved, why, scenario.practice().id());
        return id;
    }

    private String explanation(Scenario scenario, UUID expectation) {
        return Objects.requireNonNull(OrganizationJobs.workspace(
                        Objects.requireNonNull(scenario.workspace().getId()))
                .call(() ->
                        jdbc.queryForObject("SELECT why FROM case_expectation WHERE id=?", String.class, expectation)));
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_000_000_000L);
    }
}

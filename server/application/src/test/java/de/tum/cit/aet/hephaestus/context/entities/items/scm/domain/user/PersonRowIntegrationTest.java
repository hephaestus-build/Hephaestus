package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ProviderPeople;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The one row of a person whom work names, for a provider with and without numbered accounts. */
class PersonRowIntegrationTest extends BaseIntegrationTest {
    private static final String SLACK = "https://slack.com";

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private PersonIdentity person;

    @BeforeEach
    void person() {
        var slack = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, SLACK)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, SLACK)));
        person = new PersonIdentity(Objects.requireNonNull(slack.getId()), "U" + UUID.randomUUID(), "T1");
    }

    @Test
    void shouldKeepOneRowForEachTeamAndRefuseASecondOne() {
        long id = store(person);

        assertThat(store(new PersonIdentity(person.serverId(), person.subject(), "T2")))
                .as("the same key in another team is another person")
                .isNotEqualTo(id);
        assertThatThrownBy(() -> store(person))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("uq_provider_user_person");
    }

    @Test
    void shouldGiveAnErasedPersonAnEmptyRow() {
        jdbc.update(
                "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,?,'ERASED')",
                UUID.randomUUID(),
                person.serverId(),
                person.subject(),
                person.teamId());

        long id = store(person);

        assertThat(jdbc.queryForObject(
                        "SELECT name IS NULL AND login = 'erased:' || id FROM provider_user WHERE id = ?",
                        Boolean.class,
                        id))
                .isTrue();
    }

    @Test
    void shouldGiveTwoWritersTheSameRow(@Autowired TransactionTemplate transactions, @Autowired ProviderPeople people)
            throws Exception {
        var first = HeldTransaction.holdIn(transactions, jdbc, () -> store(person));
        var second = CompletableFuture.supplyAsync(
                () -> transactions.execute(status -> people.idOf(person)),
                task -> Thread.startVirtualThread(OrganizationJobs.capture(task)));
        first.commitAfter(second, () -> assertThat(second).isNotDone());

        var stored = users.findByServerIdAndProviderUserKeyAndProviderTeamId(
                        person.serverId(), person.subject(), person.providerTeamId())
                .orElseThrow();
        assertThat(second.get(20, TimeUnit.SECONDS)).isEqualTo(stored.getId());
        assertThat(stored.getName()).isEqualTo("Ada");
    }

    @Test
    void shouldGiveOnlyAnAccountWithoutATeamANumber() {
        long id = store(new PersonIdentity(person.serverId(), "42", null));
        store(new PersonIdentity(person.serverId(), "42", "T1"));

        assertThat(users.findIdByNativeIdAndServerId(42L, person.serverId())).contains(id);
    }

    private long store(PersonIdentity who) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO provider_user(server_id,provider_user_key,provider_team_id,name) VALUES (?,?,?,'Ada')"
                        + " RETURNING id",
                Long.class,
                who.serverId(),
                who.subject(),
                who.providerTeamId()));
    }
}

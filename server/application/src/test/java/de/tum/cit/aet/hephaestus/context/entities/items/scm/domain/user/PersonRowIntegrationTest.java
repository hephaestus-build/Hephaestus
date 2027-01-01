package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The one row of a person whom work names, for a provider with and without numbered accounts. */
class PersonRowIntegrationTest extends BaseIntegrationTest {
    private static final String SLACK = "https://slack.com";

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private PlatformTransactionManager transactions;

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
    void shouldKeepOneRowForEachTeamAndFillOnlyAnEmptyName() {
        long id = idOf(person, null);

        assertThat(idOf(person, "Ada")).isEqualTo(id);
        assertThat(name(id)).isEqualTo("Ada");
        assertThat(idOf(person, "Another name")).isEqualTo(id);
        assertThat(name(id)).as("a stored name stays").isEqualTo("Ada");
        assertThat(idOf(new PersonIdentity(person.serverId(), person.subject(), "T2"), "Ada"))
                .as("the same key in another team is another person")
                .isNotEqualTo(id);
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

        long id = idOf(person, "Ada");

        assertThat(idOf(person, "Ada")).isEqualTo(id);
        assertThat(jdbc.queryForObject(
                        "SELECT name IS NULL AND login = 'erased:' || id FROM provider_user WHERE id = ?",
                        Boolean.class,
                        id))
                .isTrue();
    }

    @Test
    void shouldGiveTwoWritersTheSameRow() throws Exception {
        var stored = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var waiting = new AtomicInteger();
        try (var writers = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = writers.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                long id = users.idOf(person, "Ada");
                stored.countDown();
                try {
                    assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException stopped) {
                    throw new IllegalStateException(stopped);
                }
                return id;
            }));
            assertThat(stored.await(30, TimeUnit.SECONDS)).isTrue();
            var second = writers.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                waiting.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                return users.idOf(person, "Ada");
            }));
            try {
                await().atMost(Duration.ofSeconds(10)).until(() -> blocked(waiting.get()));
            } finally {
                release.countDown();
            }

            assertThat(second.get(30, TimeUnit.SECONDS)).isEqualTo(first.get(30, TimeUnit.SECONDS));
        }
    }

    @Test
    void shouldRefuseASecondRowOfTheSamePerson() {
        idOf(person, null);

        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO provider_user(server_id,provider_user_key,provider_team_id) VALUES (?,?,?)",
                        person.serverId(),
                        person.subject(),
                        person.teamId()))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("uq_provider_user_person");
    }

    private long idOf(PersonIdentity who, @Nullable String name) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> users.idOf(who, name)));
    }

    private @Nullable String name(long id) {
        return jdbc.queryForObject("SELECT name FROM provider_user WHERE id = ?", String.class, id);
    }

    private boolean blocked(int pid) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT cardinality(pg_blocking_pids(?)) > 0", Boolean.class, pid));
    }
}

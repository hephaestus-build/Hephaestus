package de.tum.cit.aet.hephaestus.mentoring.together;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentoring.together.Answer.Reason;
import de.tum.cit.aet.hephaestus.mentoring.together.Answer.Refused;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import jakarta.persistence.EntityManagerFactory;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import javax.sql.DataSource;
import org.hibernate.boot.model.naming.PhysicalNamingStrategySnakeCaseImpl;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/** The server goes on with a comment that the engine before the runtime wrote and that nobody could prove. */
@Tag("database")
class MigratedSendTest {
    /** The feedback d5 of db/stored-work/feedback.sql. */
    private static final String SEND = "before:9872:00000000-0000-4000-8000-0000000097f5";

    private static final long WORKSPACE = 9801;
    private static final long ITEM = 9872;
    private static final long PERSON = 9812;
    private static final EntryKey UNPROVEN =
            new EntryKey(UUID.fromString("00000000-0000-4000-8000-0000000097b8"), People.person(PERSON), Place.WORK);

    private static final String SEND_ROW =
            "SELECT concat_ws('|', state, receipt, settled_by, settled_at IS NOT NULL) FROM send_intent";
    private static final String ENTRY_ROW = """
            SELECT concat_ws('|', state, receipt, unsure) FROM feedback_plan
            WHERE problem_id = '00000000-0000-4000-8000-0000000097b8' AND place = 'WORK'
            """;

    @Test
    void shouldCountAMigratedCommentAsToldOnceAPersonSeesItOnTheWork() throws Exception {
        settled(true, (database, sends) -> {
            assertThat(column(database, SEND_ROW)).containsExactly("CONFIRMED|seen by a person|9812|t");
            assertThat(column(database, ENTRY_ROW)).containsExactly("SAID|seen by a person|f");
            assertThat(sends.attempt(WORKSPACE, ITEM, SEND).go()).isFalse();
            assertThat(sends.send(WORKSPACE, ITEM, again()))
                    .isInstanceOfSatisfying(
                            Refused.class,
                            refused -> assertThat(refused.reason()).isEqualTo(Reason.HELD));
        });
    }

    @Test
    void shouldFreeTheEntryOfAMigratedCommentThatAPersonDoesNotSeeOnTheWork() throws Exception {
        settled(false, (database, sends) -> {
            assertThat(column(database, SEND_ROW)).containsExactly("NOT_ATTEMPTED|9812|t");
            assertThat(column(database, ENTRY_ROW)).containsExactly("PLANNED|f");
            assertThat(sends.attempt(WORKSPACE, ITEM, SEND).go()).isFalse();
        });
    }

    private static void settled(boolean posted, BiConsumer<TestDatabase, ItemSends> then) throws Exception {
        TestDatabase database = migrated();
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(DataSource.class, () -> PracticeMigrationFixture.dataSource(database));
            context.register(Sending.class);
            context.refresh();
            var sends = context.getBean(ItemSends.class);
            sends.settle(WORKSPACE, ITEM, SEND, PERSON, posted);
            then.accept(database, sends);
        }
    }

    /** The same point once more, from a session that read all news. */
    private static Send again() {
        return new Send(
                "again",
                Sessions.shared(ITEM),
                Intent.Kind.TELL,
                List.of(UNPROVEN),
                List.of(),
                Long.MAX_VALUE,
                "The same words.",
                List.of(),
                Map.of(UNPROVEN, "The same words."));
    }

    private static TestDatabase migrated() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "migrated_send_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", "-feat-runtime.xml");
        for (var part : List.of("people", "results", "feedback")) {
            PracticeMigrationFixture.execute(
                    database,
                    new ClassPathResource("db/stored-work/" + part + ".sql")
                            .getContentAsString(StandardCharsets.UTF_8));
        }
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "prod");
        return database;
    }

    /** The sends on their own rows, without the rest of the server. */
    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @EnableJpaRepositories(basePackageClasses = ItemSends.class)
    static class Sending {
        @Bean
        LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource database) {
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(database);
            factory.setPackagesToScan(ItemSends.class.getPackageName());
            // Without META-INF/orm.xml, which maps entities of other modules.
            factory.setMappingResources();
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(
                    Map.of("hibernate.physical_naming_strategy", PhysicalNamingStrategySnakeCaseImpl.class.getName()));
            return factory;
        }

        @Bean
        PlatformTransactionManager transactionManager(EntityManagerFactory factory) {
            return new JpaTransactionManager(factory);
        }

        @Bean
        PlanLock planLock(
                ItemNumberRepository numbers,
                ItemNewsRepository news,
                PlanProblemRepository problems,
                PlanEntryRepository entries,
                SendIntentRepository intents,
                EndedSessionRepository ended,
                PersonQuietRepository quiet,
                ApplicationEventPublisher events) {
            // The login of this test reads every workspace, and the migrated item has its number already.
            return new PlanLock(
                    mock(OwnerScope.class),
                    mock(WorkItems.class),
                    numbers,
                    news,
                    problems,
                    entries,
                    intents,
                    ended,
                    quiet,
                    Clock.systemUTC(),
                    events);
        }

        @Bean
        ItemSends itemSends(
                PlanLock locks, PlanEntryRepository entries, SendIntentRepository intents, SendPassRepository passes) {
            return new ItemSends(locks, entries, intents, passes, mock(WorkspaceLocks.class), Clock.systemUTC());
        }
    }
}

package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService.CopyHandler;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService.ListedCopy;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Current;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.actions.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.actions.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackPostTestSupport;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends;
import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.SharedTestDoubles;
import de.tum.cit.aet.hephaestus.testconfig.TestAsyncConfiguration;
import de.tum.cit.aet.hephaestus.testconfig.TestSecurityConfig;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** The server of this release exports and erases what the upgrade kept of a person whose conversations it deleted. */
@SpringBootTest
@ActiveProfiles("test")
@Import({TestSecurityConfig.class, TestAsyncConfiguration.class, SharedTestDoubles.AgentRuntime.class})
@Tag("integration")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MigratedPersonDataIntegrationTest {
    private static final long PERSON = 9811;
    private static final long COLLEAGUE = 9812;
    private static final long ADMINISTRATOR = 9819;
    private static final long WORKSPACE = 9801;
    private static final String QUESTION = "00000000-0000-4000-8000-0d1098979898";
    private static final String ANSWER_IN_SLACK = "slack:T98979898/D98979898/103.1?question=" + QUESTION;
    /** The comment f5 of the feedback d5 in db/stored-work/feedback.sql, which nobody could prove. */
    private static final String UNPROVEN_COPY = "00000000-0000-4000-8000-0000000097f5";

    private static final TestDatabase DATABASE = upgraded();

    @Autowired
    private ExportRunner exports;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ItemSends sends;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private ApplicationContext context;

    private final JdbcTemplate owner = new JdbcTemplate(PracticeMigrationFixture.dataSource(DATABASE));

    @DynamicPropertySource
    static void readTheUpgradedDatabase(DynamicPropertyRegistry registry) {
        var application = PostgreSQLTestContainer.asApplication(DATABASE);
        registry.add("spring.liquibase.enabled", () -> false);
        registry.add("spring.datasource.url", application::jdbcUrl);
        registry.add("spring.datasource.username", application::username);
        registry.add("spring.datasource.password", application::password);
    }

    @Test
    void shouldExportAndEraseWhatTheUpgradeKeptOfAPerson() {
        assertThat(exported(PERSON)).contains("Write smaller pull requests.").doesNotContain("words 98979898");

        // The answer is still in Slack, so the erasure must know its place and delete it there.
        var preview = personData.preview(ADMINISTRATOR, PERSON, List.of());
        assertThat(preview.copies()).contains(new ListedCopy(WORKSPACE, ANSWER_IN_SLACK, CopyHandler.HEPHAESTUS));
        UUID request = preview.request().getId();
        personData.requestErasure(request, ADMINISTRATOR, true, false);
        personData.run(request);
        assertThat(slackDeletes()).containsExactly(ANSWER_IN_SLACK);
        personData.run(request);

        var receipt = personData.get(request).request();
        assertThat(receipt.getState())
                .as("erasure failure: %s", receipt.getFailureCode())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(rows("learning_goal", "account_id", PERSON)).isZero();
        assertThat(rows("feedback_copy_location", "person_account_id", PERSON)).isZero();
        assertThat(rows("agent_action", "subject_account_id", PERSON)).isZero();
        assertThat(rows("learning_goal", "account_id", COLLEAGUE)).isOne();
        assertThat(exported(COLLEAGUE)).contains("Ask earlier.");
    }

    /** The send of the upgrade has no action row, so only the copy still says where the comment is. */
    @Test
    void shouldStillListAMigratedCommentForAnErasureOnceAPersonSeesItOnTheWork() {
        assertThat(copiesOfTheUnprovenComment()).isOne();

        sends.settle(WORKSPACE, 9872, "before:9872:" + UNPROVEN_COPY, COLLEAGUE, true);

        assertThat(rows("send_intent", "settled_by", COLLEAGUE)).isOne();
        assertThat(copiesOfTheUnprovenComment()).isOne();
    }

    private long copiesOfTheUnprovenComment() {
        return personData.preview(ADMINISTRATOR, COLLEAGUE, List.of()).copies().stream()
                .filter(copy -> copy.locator().contains(UNPROVEN_COPY))
                .count();
    }

    private String exported(long account) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(account);
            return exports.render(new Current(account), null).toString();
        }));
    }

    /** Runs the delete of the answer with a Slack that says yes, and returns what it was asked to delete. */
    private List<String> slackDeletes() {
        var asked = new ArrayList<String>();
        var slack = SlackPostTestSupport.deleting(context, (workspace, locator, admitted) -> {
            if (!admitted.getAsBoolean()) return new SlackReplyDeletion.Outcome.Transient("not_admitted", null);
            asked.add(locator);
            return new SlackReplyDeletion.Outcome.Deleted();
        });
        String lane = "slack_reply:" + QUESTION;
        await().atMost(Duration.ofSeconds(30)).until(() -> {
            ActionTestSupport.due(owner, lane);
            return ActionTestSupport.runLane(executor, owner, lane, slack).isPresent();
        });
        return asked;
    }

    private long rows(String table, String column, long account) {
        Long count = owner.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE " + column + " = ?", Long.class, account);
        return count == null ? 0 : count;
    }

    private static TestDatabase upgraded() {
        String name = "migrated_person_data";
        try {
            var database = PostgreSQLTestContainer.createDatabase(name);
            PracticeMigrationFixture.upgradeBefore(database, "prod", "-feat-runtime.xml");
            for (String part : List.of("people", "results", "feedback", "open-review", "conversation"))
                PracticeMigrationFixture.execute(
                        database,
                        new ClassPathResource("db/stored-work/" + part + ".sql")
                                .getContentAsString(StandardCharsets.UTF_8));
            PracticeMigrationFixture.execute(database, """
                    INSERT INTO account (id, display_name, status, app_role)
                    VALUES (9819, 'Invented Admin', 'ACTIVE', 'APP_ADMIN')
                    """);
            PostgreSQLTestContainer.applyDatabaseRoles(name);
            PostgreSQLTestContainer.runDatabaseMigration(PostgreSQLTestContainer.asOwner(database), "prod");
            return database;
        } catch (Exception failure) {
            throw new IllegalStateException("The database was not upgraded", failure);
        }
    }
}

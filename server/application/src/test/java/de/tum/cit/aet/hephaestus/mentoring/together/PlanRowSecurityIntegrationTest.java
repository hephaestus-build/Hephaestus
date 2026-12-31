package de.tum.cit.aet.hephaestus.mentoring.together;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The rows of the feedback plans, as the role of the application sees them. */
class PlanRowSecurityIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final List<String> TABLES = List.of(
            "item_news_head",
            "item_news",
            "feedback_plan_problem",
            "feedback_plan",
            "send_intent",
            "feedback_plan_advice",
            "send_pass",
            "feedback_plan_ended_session",
            "person_quiet",
            "session_item_read",
            "session_person");

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlanPurgeContributor purge;

    @Autowired
    private TransactionTemplate transactions;

    private long ws;
    private long other;
    private long maya;
    private long jonas;

    @BeforeEach
    void setUpTwoWorkspaces() {
        User author = persistUser("rows-maya");
        ws = createWorkspace("rows", "Hephaestus", "rows-org", AccountType.ORG, author)
                .getId();
        other = createWorkspace("rows-other", "Hephaestus", "rows-other-org", AccountType.ORG, author)
                .getId();
        maya = accountId(author);
        jonas = accountId(persistUser("rows-jonas"));
        for (long workspace : List.of(ws, other)) {
            seed(workspace, List.of(maya, jonas));
        }
    }

    @ParameterizedTest
    @FieldSource("TABLES")
    void shouldOpenATableOnlyToTheWorkOfItsWorkspace(String table) {
        assertThat(workspacesIn(jdbc, table)).isEmpty();
        String foreign = Objects.requireNonNull(owner.queryForObject(
                "SELECT to_jsonb(t)::text FROM " + table + " t WHERE workspace_id = ? LIMIT 1", String.class, other));

        transactions.executeWithoutResult(_ -> {
            owners.ofWorkspaceJob(ws);
            assertThat(workspacesIn(jdbc, table)).containsExactly(ws);
            assertThat(jdbc.update("UPDATE " + table + " SET workspace_id = ? WHERE workspace_id = ?", ws, other))
                    .isZero();
            assertThat(jdbc.update("DELETE FROM " + table + " WHERE workspace_id = ?", other))
                    .isZero();
        });
        assertThatThrownBy(() -> transactions.executeWithoutResult(_ -> {
                    owners.ofWorkspaceJob(ws);
                    jdbc.update(
                            "INSERT INTO " + table + " SELECT * FROM jsonb_populate_record(NULL::" + table
                                    + ", CAST(? AS jsonb))",
                            foreign);
                }))
                .rootCause()
                .hasMessageContaining("row-level security");
        assertThat(workspacesIn(owner, table)).contains(ws, other);
    }

    @Test
    void shouldKeepTheAdviceForAnotherPersonClosedToAnAccount() {
        transactions.executeWithoutResult(_ -> {
            owners.ofJob(jonas);
            assertThat(workspacesIn(jdbc, "feedback_plan_advice")).isEmpty();
            assertThat(jdbc.queryForList(
                            "SELECT r->>'text' FROM person_plan_rows('feedback_plan_advice') r", String.class))
                    .containsExactlyInAnyOrder("advice " + ws + "/" + jonas, "advice " + other + "/" + jonas);
            assertThat(jdbc.queryForList(
                            "SELECT r->>'text' FROM erase_person_plan_rows('feedback_plan_advice') r", String.class))
                    .hasSize(2);
        });
        assertThat(owner.queryForList(
                        "SELECT text FROM feedback_plan_advice WHERE workspace_id IN (?,?)", String.class, ws, other))
                .containsExactlyInAnyOrder("advice " + ws + "/" + maya, "advice " + other + "/" + maya);
    }

    @Test
    void shouldRefuseARequestThatNoAccountIsBoundToAndAClaimThatNobodyVerified() {
        assertThat(TABLES)
                .filteredOn(table -> !table.equals("item_news_head") && !table.equals("feedback_plan_problem"))
                .allSatisfy(table -> {
                    for (String function : List.of("person_plan_rows", "erase_person_plan_rows")) {
                        assertThatThrownBy(() -> jdbc.queryForObject(
                                        "SELECT count(*) FROM " + function + "(?)", Long.class, table))
                                .as("%s of %s", function, table)
                                .rootCause()
                                .hasMessageContaining(function + ": no account is bound");
                    }
                });
        assertThatThrownBy(() -> jdbc.queryForObject(
                        "SELECT count(*) FROM claim_person_plan_rows(?,?)", Long.class, jonas, maya))
                .rootCause()
                .hasMessageContaining("admission required");
        owner.update("UPDATE account SET status = 'UNCLAIMED' WHERE id = ?", jonas);
        assertThatThrownBy(() -> jdbc.queryForObject(
                        "SELECT count(*) FROM claim_person_plan_rows(?,?)", Long.class, jonas, jonas))
                .rootCause()
                .hasMessageContaining("not claimed");
    }

    @Test
    void shouldLeaveNothingOfAPurgedWorkspace() {
        transactions.executeWithoutResult(_ -> purge.deleteBoundRows(ws));

        assertThat(TABLES)
                .allSatisfy(table ->
                        assertThat(workspacesIn(owner, table)).contains(other).doesNotContain(ws));
    }

    private static List<Long> workspacesIn(JdbcTemplate reader, String table) {
        return reader.query("SELECT DISTINCT workspace_id FROM " + table, (row, _) -> row.getLong(1));
    }

    /** One row in each table for each of the people. */
    private void seed(long workspace, List<Long> people) {
        long item = Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_tool,source_id) VALUES (?,'scm.pull_request','GITHUB',7301) RETURNING id",
                Long.class,
                workspace));
        owner.update("INSERT INTO item_news_head(item_id,workspace_id,n,revision) VALUES (?,?,1,'A')", item, workspace);
        for (long person : people) {
            UUID problem = UUID.randomUUID();
            String mentor = Sessions.mentor(workspace, person);
            owner.update("""
                    INSERT INTO feedback_plan_problem(item_id,workspace_id,problem_id,state,version,revision,personal,
                        serious,places,names) VALUES (?,?,?,'OPEN',1,'A',false,false,'{}','{}')
                    """, item, workspace, problem);
            owner.update("""
                    INSERT INTO feedback_plan(item_id,workspace_id,problem_id,person,account_id,place,state,owes,
                        took_back,unsure,elsewhere)
                    VALUES (?,?,?,CAST(? AS text),?,'WORK','PLANNED',false,false,false,false)
                    """, item, workspace, problem, person, person);
            owner.update("""
                    INSERT INTO send_intent(item_id,workspace_id,intent_key,by_session,kind,covers,parts,depends_on,seen,state)
                    VALUES (?,?,?,?,'TELL','{}','{}','{}',1,'SAVED')
                    """, item, workspace, "send-" + person, mentor);
            owner.update("""
                    INSERT INTO item_news(item_id,workspace_id,n,news_id,what,touches,stops,by_session)
                    VALUES (?,?,?,?,'being said','{}','NEVER',?)
                    """, item, workspace, person, "news-" + person, mentor);
            owner.update(
                    "INSERT INTO feedback_plan_advice(item_id,workspace_id,account_id,kind,text,n)"
                            + " VALUES (?,?,?,'WAIT',?,1)",
                    item,
                    workspace,
                    person,
                    "advice " + workspace + "/" + person);
            owner.update(
                    "INSERT INTO person_quiet(workspace_id,account_id,quiet_until)"
                            + " VALUES (?,?,now() + interval '1 day')",
                    workspace,
                    person);
            owner.update(
                    "INSERT INTO send_pass(item_id,workspace_id,sender,n) VALUES (?,?,?,1)", item, workspace, mentor);
            owner.update(
                    "INSERT INTO session_item_read(item_id,workspace_id,session,n) VALUES (?,?,?,1)",
                    item,
                    workspace,
                    mentor);
            owner.update(
                    "INSERT INTO feedback_plan_ended_session(item_id,workspace_id,session) VALUES (?,?,?)",
                    item,
                    workspace,
                    mentor);
            owner.update(
                    "INSERT INTO session_person(workspace_id,session,subject) VALUES (?,?,CAST(? AS text))",
                    workspace,
                    Sessions.work(item),
                    person);
        }
    }
}

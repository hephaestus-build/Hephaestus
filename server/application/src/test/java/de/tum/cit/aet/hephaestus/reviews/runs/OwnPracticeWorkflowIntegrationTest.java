package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.workflows.Criteria;
import de.tum.cit.aet.hephaestus.reviews.workflows.OwnPracticeClient;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowInUse;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowsInUse;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/** A practice that an admin wrote gets an ordinary Workflow. */
class OwnPracticeWorkflowIntegrationTest extends BaseIntegrationTest {
    private static final String PRACTICE = "says-who-tests-it";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private PublishedCriteria published;

    @Autowired
    private WorkflowsInUse inUse;

    @Autowired
    private ItemDescriptorRegistry items;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WebTestClient http;

    /** The rows of a Workflow open for one workspace only, and the owner of the tables reads them all. */
    private final JdbcClient rows = JdbcClient.create(PostgreSQLTestContainer.ownerJdbc());

    private Scenario scenario;
    private long workspace;
    private OwnPracticeClient admin;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        workspace = id(scenario);
        admin = adminOf(scenario);
        admin.create(PRACTICE, "The work names who tests it.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"pull_request", "issue", "thread", "document", "design"})
    void shouldReviewTheWorkOfEachToolThatHasThisKindAndStartOnlyAtEventsThatItSends(String itemKind) {
        admin.check(PRACTICE, itemKind)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.key")
                .isEqualTo(PRACTICE)
                .jsonPath("$.name")
                .isEqualTo("Words of the team")
                .jsonPath("$.on")
                .isEqualTo(true)
                .jsonPath("$.madeFrom")
                .isEqualTo(PRACTICE)
                .jsonPath("$.practices[0].key")
                .isEqualTo(PRACTICE);

        var workflow = own(workspace);
        var tools = items.all().stream()
                .filter(ItemDescriptor::reviewable)
                .filter(tool -> items.common(tool.kind()).equals(workflow.itemKind()))
                .toList();
        assertThat(tools).isNotEmpty().allMatch(tool -> workflow.canReview(tool, items.declared(tool.kind())));
        var sent = tools.stream()
                .flatMap(tool -> items.declared(tool.kind()).events().keySet().stream())
                .map(EventType::wire)
                .collect(Collectors.toSet());
        assertThat(sent).containsAll(workflow.events());
    }

    @Test
    void shouldGetANewVersionWithEachVersionOfThePracticeAndNeverTurnItselfOn() {
        check("issue");
        long first = own(workspace).versionId();

        admin.change(PRACTICE, 1, "The work names who tests it, and when.");

        long second = own(workspace).versionId();
        assertThat(second).isNotEqualTo(first);
        assertThat(expectation(second)).isEqualTo("The work names who tests it, and when.");
        assertThat(expectation(first)).isEqualTo("The work names who tests it.");

        turn(false);
        admin.change(PRACTICE, 2, "Words while it is off.");
        assertThat(running(workspace)).isEmpty();
        turn(true);
        assertThat(expectation(own(workspace).versionId())).isEqualTo("Words while it is off.");

        // An earlier version of the practice has its version of the Workflow already.
        admin.send(HttpMethod.POST, "/learning/entries/" + PRACTICE + "/versions/1/use", Map.of("currentVersion", 3))
                .expectStatus()
                .is2xxSuccessful()
                .expectBody(Void.class);
        assertThat(own(workspace).versionId()).isEqualTo(first);
    }

    /** A run asks with the basis of the version in use, and each answer names the question version that has it. */
    @Test
    void shouldAskWithTheNewWordsWhenAnAdminChangesAPracticeThatAShippedWorkflowChecks(
            @Autowired ApplicationEventPublisher events, @Autowired Criteria criteria, @Autowired OwnerScope owners) {
        String practice = "closed-issue-outcome-recorded";
        transactions.executeWithoutResult(status -> events.publishEvent(new WorkspaceCreatedEvent(workspace)));
        String workflow = rows.sql("""
                SELECT DISTINCT h.workflow_key FROM workflow_head h
                JOIN reviews.workflow_version_criterion w ON w.workflow_version_id=h.active_version_id
                JOIN reviews.criterion_basis b ON b.criterion_version_id=w.criterion_version_id
                JOIN learning_entry e ON e.id=b.learning_entry_id
                WHERE h.workspace_id=:workspace AND e.key=:practice
                """)
                .param("workspace", workspace)
                .param("practice", practice)
                .query(String.class)
                .single();

        admin.change(practice, 1, "Say in the issue what came of it.");

        var asked = Objects.requireNonNull(transactions.execute(status -> {
            long version = inUse.all(workspace).stream()
                    .filter(one -> one.key().equals(workflow))
                    .findFirst()
                    .orElseThrow()
                    .versionId();
            owners.keepWorkspaceJob(workspace);
            return criteria.of(workspace, version).orElseThrow().all();
        }));
        var about = asked.stream()
                .filter(one -> rows.sql("""
                        SELECT EXISTS (SELECT FROM reviews.criterion_basis b JOIN learning_entry e ON e.id=b.learning_entry_id
                            WHERE b.criterion_version_id=:question AND e.key=:practice)
                        """)
                        .param("question", one.versionId())
                        .param("practice", practice)
                        .query(Boolean.class)
                        .single())
                .toList();
        assertThat(about).isNotEmpty().allSatisfy(one -> {
            assertThat(one.basis().toString()).contains("Say in the issue what came of it.");
            assertThat(rows.sql("""
                            SELECT b.learning_entry_version_id=e.current_version_id FROM reviews.criterion_basis b
                            JOIN learning_entry e ON e.id=b.learning_entry_id
                            WHERE b.criterion_version_id=:question AND e.key=:practice
                            """)
                            .param("question", one.versionId())
                            .param("practice", practice)
                            .query(Boolean.class)
                            .list())
                    .as("the record names the new version of the practice")
                    .containsOnly(true);
        });
    }

    @Test
    void shouldReviewNothingWhileThePracticeIsArchivedAndKeepTheChoiceOfTheAdmin() {
        check("pull_request");

        admin.state(PRACTICE, LearningState.ARCHIVED);

        assertThat(running(workspace)).isEmpty();
        admin.send(HttpMethod.GET, "/workflows", null)
                .expectBody()
                .jsonPath("$[?(@.key=='" + PRACTICE + "')].practices[0].archived")
                .isEqualTo(true)
                .jsonPath("$[?(@.key=='" + PRACTICE + "')].on")
                .isEqualTo(true);
        admin.check(PRACTICE, "pull_request").expectStatus().isBadRequest().expectBody(Void.class);

        admin.state(PRACTICE, LearningState.ACTIVE);
        assertThat(running(workspace)).hasSize(1);
    }

    @Test
    void shouldLeaveWhatAnAdminEditedByHandUntilTheAdminAsksForThePracticeAgain() {
        check("issue");
        long made = own(workspace).versionId();
        rows.sql("""
                INSERT INTO workflow_version(workspace_id,workflow_key,version,digest,files,runtime_package,created_at)
                SELECT workspace_id,workflow_key,version+1,repeat('e',64),files,runtime_package,now()
                FROM workflow_version WHERE id=:version
                """).param("version", made).update();
        rows.sql("""
                INSERT INTO reviews.workflow_version_criterion(workspace_id,workflow_version_id,workflow_key,key,
                    criterion_version_id,criterion_id,position)
                SELECT c.workspace_id,v.id,c.workflow_key,c.key,c.criterion_version_id,c.criterion_id,c.position
                FROM reviews.workflow_version_criterion c JOIN workflow_version v ON v.workspace_id=c.workspace_id
                  AND v.workflow_key=c.workflow_key AND v.digest=repeat('e',64)
                WHERE c.workflow_version_id=:version
                """).param("version", made).update();
        rows.sql("""
                UPDATE workflow_head h SET active_version_id=v.id FROM workflow_version v
                WHERE v.workspace_id=h.workspace_id AND v.workflow_key=h.workflow_key AND v.digest=repeat('e',64)
                """).update();
        long edited = own(workspace).versionId();

        admin.change(PRACTICE, 1, "Other words.");
        assertThat(own(workspace).versionId()).isEqualTo(edited);
        saysItIsEditedByHand(true);

        check("issue");
        saysItIsEditedByHand(false);
        assertThat(expectation(own(workspace).versionId())).isEqualTo("Other words.");
    }

    @Test
    void shouldReviewAnotherKindOfWorkInsteadWhenTheAdminChoosesIt() {
        check("issue");
        check("thread");

        assertThat(running(workspace))
                .singleElement()
                .satisfies(workflow -> assertThat(workflow.itemKind()).isEqualTo("thread"));
    }

    @Test
    void shouldGiveNoWorkflowToAPageThatSaysNoKindOfWorkOrIsNoPractice() {
        assertThat(running(workspace)).as("a page that is only for reading").isEmpty();
        admin.create("how-we-test", LearningType.GUIDE, "A guide.");
        admin.publish("how-we-test");
        admin.create("nobody-read-it", LearningType.PRACTICE, "A draft.");

        refused("how-we-test", "issue", HttpStatus.NOT_FOUND);
        refused("nobody-read-it", "issue", HttpStatus.NOT_FOUND);
        refused("not-there", "issue", HttpStatus.NOT_FOUND);
        refused(PRACTICE, "repository", HttpStatus.BAD_REQUEST);
        assertThat(running(workspace)).isEmpty();
    }

    @Test
    void shouldNotAskTwiceAboutAPracticeThatAnotherWorkflowChecks() {
        long entry = published.practice(workspace, "asked-already", "Words.");
        assertThat(entry).isPositive();
        published.publish(workspace, "asks-already", 1, """
                {"name":"Asks already","on":{"item":"issue","events":["opened"]},"reads":[],"criteria":[{"key":"it",
                "question":"Is it?","expectation":"It is.","instructions":"Judge it.","form":"DECISION",
                "basis":[{"kind":"PRACTICE","practice":"asked-already"}],"options":[
                {"key":"not_met","label":"No","description":"No.","interpretation":"NOT_MET"},
                {"key":"met","label":"Yes","description":"Yes.","interpretation":"MET"}]}]}
                """, "{\"graph\":{\"name\":\"Asks already\"},\"roles\":[]}");

        refused("asked-already", "issue", HttpStatus.BAD_REQUEST);
    }

    @Test
    void shouldKeepThePracticesOfTwoWorkspacesWithOneKeyApart() {
        var other = data.inAnotherWorkspace(scenario);
        var there = adminOf(other);
        there.create(PRACTICE, "Words of the other team.");
        check("issue");
        there.check(PRACTICE, "thread").expectStatus().isOk().expectBody(Void.class);

        admin.change(PRACTICE, 1, "Other words here.");
        turn(false);

        assertThat(running(workspace)).isEmpty();
        var theirs = own(id(other));
        assertThat(theirs.itemKind()).isEqualTo("thread");
        assertThat(expectation(theirs.versionId())).isEqualTo("Words of the other team.");
        new OwnPracticeClient(http, scenario.workspace().getWorkspaceSlug(), there.token())
                .check(PRACTICE, "issue")
                .expectStatus()
                .value(status -> assertThat(status).isIn(403, 404))
                .expectBody(Void.class);
    }

    @Test
    void shouldGiveTheNewWordsToAWorkflowThatIsOffAndToItsDraftAndTakeTheEarlierVersionBack() {
        String practice = "asked-by-hand";
        published.practice(workspace, practice, "Words.");
        long first = published
                .publish(workspace, "by-hand", 1, """
                {"name":"By hand","on":{"item":"issue","events":["opened"]},"reads":[],"criteria":[{"key":"it",
                "question":"Is it?","expectation":"It is.","instructions":"Judge it.","form":"DECISION",
                "basis":[{"kind":"PRACTICE","practice":"asked-by-hand"}],"options":[
                {"key":"not_met","label":"No","description":"No.","interpretation":"NOT_MET"},
                {"key":"met","label":"Yes","description":"Yes.","interpretation":"MET"}]}]}
                """, "{\"graph\":{\"name\":\"By hand\"},\"roles\":[]}")
                .version();
        rows.sql("""
                UPDATE workflow_head SET off_version_id=active_version_id,draft_version_id=active_version_id,
                  active_version_id=NULL,turned_off_at=now()
                WHERE workspace_id=:workspace AND workflow_key='by-hand'
                """).param("workspace", workspace).update();

        admin.change(practice, 1, "Other words.");
        var second = placesOf("by-hand");
        assertThat(second.get("active_version_id")).as("it stays off").isNull();
        assertThat(second.get("off_version_id")).isNotEqualTo(first).isEqualTo(second.get("draft_version_id"));
        assertThat(second.get("draft_revision")).isEqualTo(1L);

        admin.change(practice, 2, "More words.");
        admin.send(HttpMethod.POST, "/learning/entries/" + practice + "/versions/2/use", Map.of("currentVersion", 3))
                .expectStatus()
                .is2xxSuccessful()
                .expectBody(Void.class);
        assertThat(placesOf("by-hand").get("off_version_id")).isEqualTo(second.get("off_version_id"));
    }

    private Map<String, @Nullable Object> placesOf(String workflow) {
        return rows.sql("""
                SELECT active_version_id,off_version_id,draft_version_id,draft_revision FROM workflow_head
                WHERE workspace_id=:workspace AND workflow_key=:workflow
                """)
                .param("workspace", workspace)
                .param("workflow", workflow)
                .query()
                .singleRow();
    }

    private void saysItIsEditedByHand(boolean edited) {
        admin.send(HttpMethod.GET, "/workflows", null)
                .expectBody()
                .jsonPath("$[?(@.key=='" + PRACTICE + "')].madeFrom")
                .isEqualTo(PRACTICE)
                .jsonPath("$[?(@.key=='" + PRACTICE + "')].editedByHand")
                .isEqualTo(edited);
    }

    private void refused(String practice, String itemKind, HttpStatus status) {
        admin.check(practice, itemKind).expectStatus().isEqualTo(status).expectBody(Void.class);
    }

    private void check(String itemKind) {
        admin.check(PRACTICE, itemKind).expectStatus().isOk().expectBody(Void.class);
    }

    private void turn(boolean on) {
        admin.send(HttpMethod.PATCH, "/workflows/" + PRACTICE, Map.of("on", on))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    private OwnPracticeClient adminOf(Scenario of) {
        return new OwnPracticeClient(http, of.workspace().getWorkspaceSlug(), ReviewIntegrationData.memberToken(of));
    }

    private static long id(Scenario of) {
        return Objects.requireNonNull(of.workspace().getId());
    }

    private WorkflowInUse own(long of) {
        var found = running(of);
        assertThat(found).hasSize(1);
        return found.getFirst();
    }

    private List<WorkflowInUse> running(long of) {
        return Objects.requireNonNull(transactions.execute(status ->
                inUse.all(of).stream().filter(one -> one.key().equals(PRACTICE)).toList()));
    }

    private String expectation(long version) {
        return rows.sql("""
                SELECT v.expectation FROM reviews.workflow_version_criterion w
                JOIN reviews.criterion_version v ON v.id=w.criterion_version_id WHERE w.workflow_version_id=:version
                """).param("version", version).query(String.class).single();
    }
}

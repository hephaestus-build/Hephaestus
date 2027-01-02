package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** What each member reads of the checks on one pull request, through the real access of its repository. */
class CheckReadersIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    @FixtureSql.Rows
    JdbcClient jdbc;

    @Autowired
    OwnChecks personal;

    @Autowired
    ItemPlans plans;

    @Autowired
    TogetherCalls together;

    @Autowired
    Members members;

    Scenario scenario;
    long workspace;
    long colleague;
    long elsewhere;

    @Override
    public long serviceWorkspaceId() {
        return workspace;
    }

    @BeforeEach
    void aPullRequestThatEachMemberMayOpen(@Autowired MonitoredPullRequestData monitored) {
        scenario = monitored.of(data.scenario());
        elsewhere = data.inAnotherWorkspace(scenario).workspace().getId();
        workspace = scenario.workspace().getId();
        colleague = Objects.requireNonNull(data.member(workspace).getId());
        assertThat(jdbc.sql("UPDATE account SET ai_choice='CLOUD',ai_choice_at=now() WHERE id IN (:both)")
                        .param("both", List.of(account(), colleague))
                        .update())
                .isEqualTo(2);
        assertThat(jdbc.sql("""
                UPDATE github.connected_repository SET visibility_class = 'WORKSPACE', proof_state = 'PROVEN',
                    proof_reason = 'PUBLIC_ON_PROVIDER', repository_visibility_confirmed_at = statement_timestamp(),
                    public_observation_at = statement_timestamp(), %s
                WHERE workspace_id = :ws
                """.formatted(WITH_CURRENT_ACCESS))
                        .param("ws", workspace)
                        .update())
                .isOne();
    }

    @Test
    void aQuoteRequiresTheRecordedImportEvenWhenTheReaderCanOpenTheWork(@Autowired CheckReaders readers) {
        var item = scenario.item().getId();
        var connection = jdbc.sql(
                        "SELECT connection_id FROM item_connection WHERE workspace_id = :ws AND item_id = :item")
                .param("ws", workspace)
                .param("item", item)
                .query(Long.class)
                .single();
        var visible = readers.withQuotes(
                workspace,
                colleague,
                access -> List.of(
                        access.mayOpen(item),
                        access.mayQuote(item, connection),
                        access.mayQuote(item, connection + 1),
                        access.mayQuote(item, null)));
        assertThat(visible).containsExactly(true, true, false, false);
        closeTheRepository();
        boolean closed = readers.withQuotes(workspace, colleague, access -> access.mayQuote(item, connection));
        assertThat(closed).isFalse();
    }

    @Test
    void onlyThePersonCanReadAnAnswerAndOnlyWhileTheWorkIsOpenCanTheySeeItsQuotes() {
        var review = data.answered(scenario, Instant.now(), ReviewAudience.PERSONAL);
        var answer = BoardAnswerRows.answerOf(review.getId());
        var reads = fixtureSql.asWorkspaceCaller(personal);

        assertThat(reads.one(workspace, colleague, answer)).isEmpty();
        assertThat(reads.oneForConversation(workspace, colleague, answer)).isEmpty();
        assertThat(reads.newest(workspace, colleague, Instant.EPOCH, 10).checks())
                .isEmpty();
        assertThat(personal.one(elsewhere, account(), answer)).isEmpty();
        assertThat(reads.one(workspace, account(), answer).orElseThrow().quotes())
                .isNotEmpty();
        assertThat(reads.oneForConversation(workspace, account(), answer)
                        .orElseThrow()
                        .quotes())
                .isNotEmpty();

        closeTheRepository();

        var closed = reads.one(workspace, account(), answer).orElseThrow();
        assertThat(closed.check().work()).isNull();
        assertThat(closed.quotes()).isEmpty();
        reads.oneForConversation(workspace, account(), answer).ifPresent(result -> {
            assertThat(result.check().work()).isNull();
            assertThat(result.quotes()).isEmpty();
        });
    }

    /** The choice keeps the work from AI, also in the session of another person. Each person still reads their own page. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepAnAnswerFromTheSessionWhenThePersonOrTheAuthorOfTheWorkChoseNoAi(boolean own) {
        var review = data.answered(scenario, Instant.now(), ReviewAudience.PERSONAL);
        var answer = BoardAnswerRows.answerOf(review.getId());
        if (!own) giveTheWorkToTheColleague();
        var reads = fixtureSql.asWorkspaceCaller(personal);
        assertThat(reads.newest(workspace, account(), Instant.EPOCH, 10).checks())
                .singleElement()
                .satisfies(check -> assertThat(check.id()).isEqualTo(answer));
        assertThat(reads.oneForConversation(workspace, account(), answer)).isPresent();

        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?",
                        own ? account() : colleague);

        var newest = reads.newest(workspace, account(), Instant.EPOCH, 10);
        assertThat(newest.checks()).isEmpty();
        assertThat(newest.withheld()).isOne();
        assertThat(reads.oneForConversation(workspace, account(), answer)).isEmpty();
        assertThat(reads.one(workspace, account(), answer)).isPresent();
    }

    private void giveTheWorkToTheColleague() {
        String subject = "9" + colleague;
        var owner = PostgreSQLTestContainer.ownerJdbc();
        long author = Objects.requireNonNull(owner.queryForObject("""
                INSERT INTO provider_user(server_id,provider_user_key,provider_team_id,login)
                SELECT server_id,?,provider_team_id,'colleague' FROM identity WHERE account_id=?
                RETURNING id
                """, Long.class, subject, account()));
        owner.update("""
                INSERT INTO identity(organization_id,account_id,server_id,provider_user_key,provider_team_id,linked_via)
                SELECT organization_id,?,server_id,?,provider_team_id,'MANUAL' FROM identity WHERE account_id=?
                """, colleague, subject, account());
        assertThat(owner.update(
                        "UPDATE github.pull_request SET author_id=? WHERE server_id=? AND CAST(native_id AS text)=?",
                        author,
                        scenario.item().getServerId(),
                        scenario.item().getNativeId()))
                .isOne();
    }

    @Test
    void shouldGiveTheWordsOfATakenFindingOnlyToTheMentorOfItsPersonWhileTheWorkIsOpenToThem() {
        var check = data.answered(scenario, Instant.now(), ReviewAudience.OPERATIONAL);
        UUID problem = BoardAnswerRows.findingOf(check.getId());
        planned(
                check,
                problem,
                BoardAnswerRows.findingVersionOf(check.getId()),
                ItemPlans.Told.onWork(People.person(account())));
        // The colleague knows the same work from another Finding.
        planned(check, UUID.randomUUID(), UUID.randomUUID(), ItemPlans.Told.inPrivate(People.person(colleague)));

        var taken = take(account(), account(), check, problem);
        assertThat(taken.path("evidence")).as(taken.toString()).singleElement().satisfies(one -> {
            assertThat(one.path("entry").asString())
                    .isEqualTo(new EntryKey(problem, People.person(account()), Place.PRIVATE).text());
            assertThat(one.path("text").asString()).startsWith("A recorded problem");
            assertThat(one.path("problem").path("id").asString()).isEqualTo(problem.toString());
            assertThat(one.path("sources").path(0).path("id").asString()).isEqualTo(Long.toString(check.getItemId()));
        });
        var refused = take(colleague, account(), check, problem);
        assertThat(refused.path("ok").asBoolean()).isFalse();
        assertThat(refused.path("evidence")).isEmpty();
        assertThat(mayAsk(account())).isInstanceOf(ServingAnswer.Go.class);
        closeTheRepository();
        assertThatThrownBy(() -> take(account(), account(), check, problem)).isInstanceOf(SecurityException.class);
    }

    /** {@link Members} is the door of every call of a personal session, so nobody takes a Finding after they left. */
    @Test
    void shouldNotServeThePersonalSessionOfAPersonWhoLeft() {
        assertThat(mayAsk(account())).isInstanceOf(ServingAnswer.Go.class);

        jdbc.sql("UPDATE membership SET left_at = now() WHERE workspace_id = :ws AND account_id = :account")
                .param("ws", workspace)
                .param("account", account())
                .update();

        assertThat(mayAsk(account())).isInstanceOf(ServingAnswer.Ended.class);
    }

    private ServingAnswer mayAsk(long person) {
        return members.mayServe(new Members.Work(
                workspace, new Members.People(Set.of(person)), ServingUse.PERSONAL_QUESTION, Instant.now()));
    }

    /** Hephaestus plans to tell this Finding, and has told it nowhere yet. */
    private void planned(Review check, UUID problem, UUID version, ItemPlans.Told told) {
        plans.reviewCompleted(
                workspace,
                check.getItemId(),
                UUID.randomUUID(),
                "review:" + version,
                Objects.requireNonNull(check.getItemVersion()),
                List.of(new ItemPlans.Update(
                        problem, version, ItemPlans.Became.SAID, "MAJOR", List.of(told), List.of(), List.of())));
    }

    /** Takes the private entry of {@code whose} as the session of {@code person}. The same token gives the same answer. */
    private JsonNode take(long person, long whose, Review check, UUID problem) {
        String session = Sessions.personal(workspace, person);
        var request = JsonNodeFactory.instance
                .objectNode()
                .put("item", Long.toString(check.getItemId()))
                .put("personal", session)
                .put("token", "turn-" + person);
        request.putArray("entries").add(new EntryKey(problem, People.person(whose), Place.PRIVATE).text());
        return together.call(workspace, session, "take", "turn-" + person, request, null);
    }

    @Test
    void shouldOpenSubmittedWorkOnlyForItsSenderUntilItExpires(
            @Autowired BoardStorageData boards, @Autowired OpenableItems work) {
        var board = boards.review(data.onOtherWork(scenario), account(), "A submitted board", Instant.now());
        var item = List.of(board.itemId());
        assertThat(work.open(workspace, account(), item).items()).containsExactly(board.itemId());
        assertThat(work.open(workspace, colleague, item).items()).isEmpty();
        boards.expire(board.versionId());
        assertThat(work.open(workspace, account(), item).items()).isEmpty();
    }

    private void closeTheRepository() {
        assertThat(jdbc.sql(
                                "UPDATE github.connected_repository SET visibility_class = 'RESTRICTED', proof_state = 'PENDING',"
                                        + " proof_reason = 'LISTING_INCOMPLETE', repository_visibility_confirmed_at = NULL,"
                                        + " public_observation_at = NULL WHERE workspace_id = :ws")
                        .param("ws", workspace)
                        .update())
                .isOne();
    }

    private long account() {
        return Objects.requireNonNull(scenario.account().getId());
    }
}

package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.errorprone.annotations.FormatMethod;
import com.google.errorprone.annotations.FormatString;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Became;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Told;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** The operations as a session calls them: who may ask, and the names that the contract gives each answer. */
class TogetherIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final UUID P1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID P2 = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Autowired
    private TogetherCalls together;

    @Autowired
    private ItemPlans plans;

    @Autowired
    private SharedEventRecorder recorder;

    @Autowired
    private ItemSends sends;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private ObjectMapper json;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData monitored;

    private long ws;
    private long item;
    private long jonas;
    private String personal;
    private String other;
    private String work;
    private String onWork;
    private String inPrivate;

    @BeforeEach
    void setUpPlan() {
        Scenario scenario = monitored.of(data.scenario());
        ws = scenario.workspace().getId();
        long maya = Objects.requireNonNull(scenario.account().getId());
        personal = Sessions.personal(ws, maya);
        jonas = Objects.requireNonNull(data.member(ws).getId());
        other = Sessions.personal(ws, jonas);
        jdbc.update("UPDATE account SET status='ACTIVE' WHERE id IN (?,?)", maya, jonas);
        item = scenario.item().getId();
        openTheRepository();
        work = Sessions.shared(item);
        String person = People.person(maya);
        onWork = new EntryKey(P1, person, Place.WORK).text();
        inPrivate = new EntryKey(P1, person, Place.PRIVATE).text();
        plans.reviewCompleted(
                ws,
                item,
                UUID.randomUUID(),
                "review-1",
                "A",
                List.of(PlanUpdates.said(ws, item, P1, "The `nightly` job has no error path.", Told.onWork(person))));
    }

    @Test
    void shouldGiveNewsUntilTheSessionHasReadIt() {
        JsonNode news = call(work, "inbox", "{'session':'%s'}", work).path("news");

        assertThat(news).hasSize(1);
        assertThat(news.path(0).path("item").asString()).isEqualTo(Long.toString(item));
        long n = news.path(0).path("n").asLong();
        call(work, "read", "{'session':'%s','messages':[],'items':[{'item':'%d','n':%d}]}", work, item, n);
        assertThat(call(work, "inbox", "{'session':'%s'}", work).path("news")).isEmpty();
        // Another session has its own reading.
        assertThat(call(personal, "inbox", "{'session':'%s'}", personal).path("news"))
                .hasSize(1);
    }

    @Test
    void shouldTakeTheRemovalOfAnAnswerAndOfAMessageOfATool() {
        for (String message :
                List.of("reply:12", "1700000002.000001", UUID.randomUUID().toString()))
            assertThat(call(
                                    personal,
                                    "removed",
                                    "{'session':'%s','conversation':'main','message':'%s'}",
                                    personal,
                                    message)
                            .path("ok")
                            .asBoolean())
                    .isTrue();
        // The first one is the answer that a tool can still hold.
        assertThat(recorder.of(SessionMessageRemoved.class, SessionMessageRemoved::workspaceId, ws))
                .hasSize(3)
                .allSatisfy(removed -> assertThat(removed.session()).isEqualTo(personal))
                .first()
                .extracting(SessionMessageRemoved::conversation, SessionMessageRemoved::message)
                .containsExactly("main", "reply:12");
    }

    @Test
    void shouldSayInThePlanThatASessionDidNotFinishAndKeepThePointsOpen() {
        String look = "{'session':'%s','matter':{'kind':'item','id':'%d'}}";
        long before =
                call(work, "look", look, work, item).path("item").path("n").asLong();

        together.unfinished(ws, work, "The turn took too long.", List.of());

        JsonNode plan = call(work, "look", look, work, item).path("item");
        // It is no news, so it wakes nobody.
        assertThat(plan.path("n").asLong()).isEqualTo(before);
        assertThat(plan.path("entries")).singleElement().satisfies(entry -> {
            assertThat(entry.path("state").asString()).isEqualTo("planned");
            assertThat(entry.path("reason").asString(""))
                    .isEqualTo("Hephaestus did not finish. The turn took too long.");
        });
        assertThat(entry(inPrivate).path("reason").asString("")).isEmpty();

        // A personal session names the items that it read. It marks only the points that it can tell.
        together.unfinished(ws, personal, "The turn could not finish.", List.of(Long.toString(item)));
        assertThat(call(personal, "look", look, personal, item).path("item").path("entries"))
                .extracting(entry -> entry.path("reason").asString(""))
                .containsExactlyInAnyOrder(
                        "Hephaestus did not finish. The turn took too long.",
                        "Hephaestus did not finish. The turn could not finish.");
    }

    @Test
    void shouldKeepAnItemFromAMentorWhileItsPersonMayNotOpenIt() {
        String look = "{'session':'%s','matter':{'kind':'item','id':'%d'}}";
        String take = "{'item':'%d','personal':'%s','token':'m1','entries':['%s']}";
        assertThat(call(personal, "look", look, personal, item).path("item").path("problems"))
                .hasSize(1);

        closeTheRepository();

        assertThatThrownBy(() -> call(personal, "take", take, item, personal, inPrivate))
                .isInstanceOf(SecurityException.class)
                .hasMessage("denied");
        assertThatThrownBy(() -> call(personal, "look", look, personal, item))
                .isInstanceOf(SecurityException.class)
                .hasMessage("denied");
        assertThat(call(personal, "inbox", "{'session':'%s'}", personal).path("news"))
                .isEmpty();
        // The session of the work itself goes on.
        assertThat(call(work, "inbox", "{'session':'%s'}", work).path("news")).hasSize(1);

        openTheRepository();

        assertThat(entry(inPrivate).path("state").asString()).isEqualTo("planned");
        assertThat(call(personal, "inbox", "{'session':'%s'}", personal).path("news"))
                .hasSize(1);
        assertThat(call(personal, "take", take, item, personal, inPrivate)
                        .path("ok")
                        .asBoolean())
                .isTrue();
    }

    /** The session words the message as a correction only when the answer names what the person already heard. */
    @Test
    void shouldNameThePointsThatASessionTakesToCorrectThem() {
        String take = "{'item':'%d','personal':'%s','token':'%s','entries':['%s']}";
        assertThat(call(personal, "take", take, item, personal, "m1", inPrivate).path("takeBack"))
                .isEmpty();
        call(
                personal,
                "spoken",
                "{'item':'%d','personal':'%s','token':'m1','outcome':'said','text':'The nightly job stops.'}",
                item,
                personal);
        plans.disputeDecided(ws, item, UUID.randomUUID(), List.of(PlanUpdates.gone(P1, Became.WITHDRAWN)));

        assertThat(call(personal, "take", take, item, personal, "m2", inPrivate).path("takeBack"))
                .extracting(JsonNode::asString)
                .containsExactly(inPrivate);
    }

    /** Hephaestus saw a free point, and then the shared session decided to tell it. One of the two tells it. */
    @Test
    void shouldRefuseAMentorThePointThatTheWorkSessionTookMeanwhile() {
        var telling = new Send(
                "w1",
                work,
                Intent.Kind.TELL,
                List.of(EntryKey.parse(onWork)),
                List.of(),
                plans.picture(ws, item).n(),
                "The nightly job has no error path.",
                List.of(),
                Map.of(),
                Set.of());

        var met = meetings.meet(
                Tx.stopping(
                        () -> call(
                                personal,
                                "take",
                                "{'item':'%d','personal':'%s','token':'m1','entries':['%s']}",
                                item,
                                personal,
                                inPrivate),
                        "feedback_delivery"),
                Tx.running(() -> sends.send(ws, item, telling)));

        assertThat(met.second()).isInstanceOf(Answer.Done.class);
        assertThat(met.first().path("reason").asString("")).isEqualTo("told");
        assertThat(entry(inPrivate).path("state").asString()).isEqualTo("closed");
        assertThat(entry(onWork).path("state").asString()).isEqualTo("saying");
    }

    @Test
    void shouldShowAPersonalProblemOnlyToTheMentorOfItsPerson() {
        String person = People.person(jonas);
        plans.reviewCompleted(
                ws,
                item,
                UUID.randomUUID(),
                "review-2",
                "A",
                List.of(PlanUpdates.said(ws, item, P2, "`reviewTone` is unfriendly.", Told.inPrivate(person))));
        String look = "{'session':'%s','matter':{'kind':'item','id':'%d'}}";

        assertThat(call(other, "look", look, other, item).toString()).contains(P2.toString(), "reviewTone");
        for (String session : List.of(personal, work)) {
            assertThat(call(session, "look", look, session, item).toString())
                    .contains(P1.toString())
                    .doesNotContain(P2.toString(), "reviewTone");
        }
    }

    /** The author reads the work too, so the words for a reviewer must not appear there. */
    @Test
    void shouldKeepWhatAReviewerIsToldOffTheWorkWhenTheAuthorIsToldTheSameProblemThere() {
        String author = People.person(Long.parseLong(personal.split("/", -1)[1]));
        String reviewer = People.person(jonas);
        plans.reviewCompleted(
                ws,
                item,
                UUID.randomUUID(),
                "review-2",
                "A",
                List.of(PlanUpdates.said(P2, Told.onWork(author), Told.inPrivate(reviewer))));

        assertThat(problem(work)).isEqualTo(Map.entry(Set.of(author), false));
        assertThat(problem(personal)).isEqualTo(Map.entry(Set.of(author), false));
        assertThat(problem(other)).isEqualTo(Map.entry(Set.of(author, reviewer), true));
        assertThat(entries(work)).containsExactly(P2 + "|" + author + "|work");
        assertThat(entries(personal))
                .containsExactlyInAnyOrder(P2 + "|" + author + "|work", P2 + "|" + author + "|private");
        assertThat(entries(other))
                .containsExactlyInAnyOrder(P2 + "|" + author + "|work", P2 + "|" + reviewer + "|private");
    }

    /** Whom the session sees on the second problem, and whether it is for the person of the session only. */
    private Map.Entry<Set<String>, Boolean> problem(String session) {
        JsonNode seen = planned(session, "problems")
                .filter(one -> P2.toString().equals(one.path("id").asString()))
                .findFirst()
                .orElseThrow();
        Set<String> people =
                seen.path("people").valueStream().map(JsonNode::asString).collect(Collectors.toSet());
        return Map.entry(people, seen.path("personal").asBoolean(false));
    }

    private List<String> entries(String session) {
        return planned(session, "entries")
                .filter(one -> P2.toString().equals(one.path("problem").asString()))
                .map(one -> one.path("key").asString())
                .toList();
    }

    private Stream<JsonNode> planned(String session, String part) {
        return look(session).path("item").path(part).valueStream();
    }

    @Test
    void shouldRefuseTheMentorOfAPersonWhoseRemovalStarted() {
        jdbc.update(
                "UPDATE account SET status='DELETING', deleted_at=now() WHERE id=?",
                Long.valueOf(personal.split("/", -1)[1]));

        assertThatThrownBy(() -> call(
                        personal,
                        "read",
                        "{'session':'%s','messages':[],'items':[{'item':'%d','n':1}]}",
                        personal,
                        item))
                .isInstanceOf(SecurityException.class);
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject("SELECT count(*) FROM session_item_read WHERE session=?", Long.class, personal))
                .isZero();
    }

    @Test
    void shouldRefuseASessionThatIsNotOnTheItemOrNamesAnother() {
        String matter = "{'session':'%s','matter':{'kind':'item','id':'%d'}}";

        assertThat(call(personal, "look", matter, personal, item).path("item").path("entries"))
                .hasSize(2);
        assertThatThrownBy(() -> call(other, "look", matter, other, item)).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> call(other, "look", matter, personal, item)).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> call(work, "quiet", "{'key':'q','personal':'%s'}", work))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void shouldTakeAPointAndFreeItWhenTheAnswerIsNotAboutIt() {
        assertThat(call(
                                personal,
                                "take",
                                "{'item':'%d','personal':'%s','token':'m1','entries':['%s']}",
                                item,
                                personal,
                                inPrivate)
                        .path("ok")
                        .asBoolean())
                .isTrue();
        assertThat(entry(onWork).path("state").asString()).isEqualTo("planned");
        call(
                personal,
                "spoken",
                "{'item':'%d','personal':'%s','token':'m1','outcome':'said','text':'Hello.'}",
                item,
                personal);

        assertThat(entry(inPrivate).path("state").asString()).isEqualTo("planned");
        assertThat(entry(onWork).path("state").asString()).isEqualTo("planned");
    }

    @Test
    void shouldNameARefusalAsTheContractDoes() {
        String leave = "{'item':'%d','by':'%s','entry':'%s','reason':'%s','because':'saidThere'}";

        JsonNode refused = call(work, "leave", leave, item, work, onWork, " ");
        assertThat(refused.path("ok").asBoolean()).isFalse();
        assertThat(refused.path("reason").asString()).isEqualTo("noReason");

        assertThat(call(work, "leave", leave, item, work, onWork, "already fixed")
                        .path("ok")
                        .asBoolean())
                .isTrue();
        assertThat(entry(onWork).path("reason").asString()).isEqualTo("already fixed");
        assertThat(entry(onWork).path("because").asString()).isEqualTo("saidThere");
        // The first answer was lost, so the session sends the same request again.
        assertThat(call(work, "leave", leave, item, work, onWork, "already fixed")
                        .path("ok")
                        .asBoolean())
                .isTrue();
        assertThat(call(work, "leave", leave, item, work, onWork, "wrong")
                        .path("reason")
                        .asString())
                .isEqualTo("held");
    }

    /** Each private step leaves what every other session receives as it was. Only the numbers go on. */
    @Test
    void shouldGiveOtherSessionsNothingOfWhatHappensInPrivate() {
        String second = new EntryKey(P2, People.person(jonas), Place.PRIVATE).text();
        plans.reviewCompleted(
                ws,
                item,
                UUID.randomUUID(),
                "review-2",
                "A",
                List.of(PlanUpdates.said(
                        ws, item, P2, "The `weekly` job has no error path.", Told.onWork(People.person(jonas)))));
        List<JsonNode> before = List.of(received(work), received(other));

        call(
                personal,
                "take",
                "{'item':'%d','personal':'%s','token':'m1','entries':['%s']}",
                item,
                personal,
                inPrivate);
        assertThat(List.of(received(work), received(other))).as("being said").isEqualTo(before);
        call(
                personal,
                "spoken",
                "{'item':'%d','personal':'%s','token':'m1','outcome':'said','text':'The nightly job stops.'}",
                item,
                personal);
        assertThat(entry(inPrivate).path("state").asString()).isEqualTo("said");
        assertThat(List.of(received(work), received(other))).as("said").isEqualTo(before);

        call(other, "leave", "{'item':'%d','by':'%s','entry':'%s','reason':'They know it'}", item, other, second);
        assertThat(received(work)).as("left out").isEqualTo(before.getFirst());
        plans.ended(ws, item, personal);
        assertThat(received(work)).as("the session ended").isEqualTo(before.getFirst());
    }

    /** The person asked for quiet in private. The work gets the outcome: a point waits, and then it does not. */
    @Test
    void shouldTellTheWorkSessionThatAPointWaitsAndNotWhoAskedForIt() {
        call(personal, "quiet", "{'key':'q1','personal':'%s','until':'2099-01-04'}", personal);

        assertThat(entry(onWork).path("blocked").asString())
                .isEqualTo("it waits; news on the item says when that changes");
        JsonNode refused = call(
                work, "say", """
                {'item':'%d','key':'w1','by':'%s','kind':'tell','covers':['%s'],'dependsOn':[],'seen':%d,
                 'text':'The nightly job has no error path.',
                 'action':{'name':'COMMENT','input':{'text':'The nightly job has no error path.'}}}
                """, item, work, onWork, plans.picture(ws, item).n());
        assertThat(refused.path("ok").asBoolean()).isFalse();
        for (JsonNode one : List.of(received(work), refused))
            assertThat(one.toString().toLowerCase(Locale.ROOT)).doesNotContain("quiet", "2099", personal, "q1");

        call(personal, "quiet", "{'key':'q2','personal':'%s'}", personal);
        assertThat(entry(onWork).path("blocked").asString()).doesNotContain("it waits");
        assertThatThrownBy(() -> call(personal, "quiet", "{'key':'q3','personal':'%s','until':'soon'}", personal))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseAnOperationThatIsNotBuilt() {
        assertThatThrownBy(() -> call(work, "start", "{}")).isInstanceOf(IllegalArgumentException.class);
    }

    private void openTheRepository() {
        assertThat(jdbc.update("""
                UPDATE github.connected_repository SET visibility_class = 'WORKSPACE', proof_state = 'PROVEN',
                    proof_reason = 'PUBLIC_ON_PROVIDER', repository_visibility_confirmed_at = statement_timestamp(),
                    public_observation_at = statement_timestamp(), %s
                WHERE workspace_id = ?
                """.formatted(WITH_CURRENT_ACCESS), ws)).isOne();
    }

    private void closeTheRepository() {
        assertThat(jdbc.update("""
                UPDATE github.connected_repository SET visibility_class = 'RESTRICTED', proof_state = 'PENDING',
                    proof_reason = 'LISTING_INCOMPLETE', repository_visibility_confirmed_at = NULL,
                    public_observation_at = NULL
                WHERE workspace_id = ?
                """, ws)).isOne();
    }

    /** Everything that a session reads of the item, without the running numbers. */
    private JsonNode received(String session) {
        var all = json.createObjectNode();
        all.set("look", look(session));
        all.set("inbox", call(session, "inbox", "{'session':'%s'}", session));
        if (session.equals(work))
            for (long person : List.of(Long.parseLong(personal.split("/", -1)[1]), jonas))
                all.set(
                        "person " + person,
                        call(
                                work,
                                "person",
                                "{'session':'%s','item':'%d','person':'%s'}",
                                work,
                                item,
                                People.person(person)));
        all.findParents("n").forEach(one -> ((ObjectNode) one).remove("n"));
        return all;
    }

    private JsonNode look(String session) {
        return call(session, "look", "{'session':'%s','matter':{'kind':'item','id':'%d'}}", session, item);
    }

    /** An entry as the session that writes in its place reads it. */
    private JsonNode entry(String key) {
        JsonNode entries = look(EntryKey.parse(key).place() == Place.WORK ? work : personal)
                .path("item")
                .path("entries");
        for (JsonNode one : entries) {
            if (key.equals(one.path("key").asString())) {
                return one;
            }
        }
        throw new AssertionError("The plan has no entry " + key);
    }

    @FormatMethod
    private JsonNode call(String session, String op, @FormatString String request, Object... values) {
        return together.call(
                ws, session, op, "key", json.readTree(request.formatted(values).replace('\'', '"')), null);
    }
}

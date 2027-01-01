package de.tum.cit.aet.hephaestus.mentoring.together;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.errorprone.annotations.FormatMethod;
import com.google.errorprone.annotations.FormatString;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans.ProblemUpdate;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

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
                "review-1",
                "A",
                List.of(new ProblemUpdate(P1, List.of(person), true, false, false, null, List.of("nightly"))));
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
        assertThat(plan.path("entries")).hasSize(2).allSatisfy(entry -> {
            assertThat(entry.path("state").asString()).isEqualTo("planned");
            assertThat(entry.path("reason").asString(""))
                    .isEqualTo(
                            entry.path("key").asString().equals(onWork)
                                    ? "Hephaestus did not finish. The turn took too long."
                                    : "");
        });

        // A personal session names the items that it read. It marks only the points that it can tell.
        together.unfinished(ws, personal, "The turn could not finish.", List.of(Long.toString(item)));
        assertThat(call(work, "look", look, work, item).path("item").path("entries"))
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
        assertThat(entry(inPrivate).path("state").asString()).isEqualTo("planned");

        openTheRepository();

        assertThat(call(personal, "inbox", "{'session':'%s'}", personal).path("news"))
                .hasSize(1);
        assertThat(call(personal, "take", take, item, personal, inPrivate)
                        .path("ok")
                        .asBoolean())
                .isTrue();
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
                Map.of());

        var met = meetings.meet(
                Tx.stopping(
                        () -> call(
                                personal,
                                "take",
                                "{'item':'%d','personal':'%s','token':'m1','entries':['%s']}",
                                item,
                                personal,
                                inPrivate),
                        "feedback_plan"),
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
                "review-2",
                "A",
                List.of(new ProblemUpdate(P2, List.of(person), true, true, false, null, List.of("reviewTone"))));
        String look = "{'session':'%s','matter':{'kind':'item','id':'%d'}}";

        assertThat(call(other, "look", look, other, item).toString()).contains(P2.toString(), "reviewTone");
        for (String session : List.of(personal, work)) {
            assertThat(call(session, "look", look, session, item).toString())
                    .contains(P1.toString())
                    .doesNotContain(P2.toString(), "reviewTone");
        }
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

    @Test
    void shouldShowTheWorkSessionADayOfQuietAndNoReason() {
        call(personal, "quiet", "{'key':'q1','personal':'%s','until':'2099-01-04'}", personal);

        JsonNode person = call(
                work,
                "person",
                "{'session':'%s','item':'%d','person':'%s'}",
                work,
                item,
                EntryKey.parse(onWork).person());

        assertThat(person.path("quietUntil").asString()).isEqualTo("2099-01-04T00:00:00Z");
        assertThatThrownBy(() -> call(personal, "quiet", "{'key':'q2','personal':'%s','until':'soon'}", personal))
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

    private JsonNode entry(String key) {
        JsonNode entries = call(work, "look", "{'session':'%s','matter':{'kind':'item','id':'%d'}}", work, item)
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

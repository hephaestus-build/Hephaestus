package de.tum.cit.aet.hephaestus.mentor.together;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.errorprone.annotations.FormatMethod;
import com.google.errorprone.annotations.FormatString;
import de.tum.cit.aet.hephaestus.mentor.together.ItemPlans.Result;
import de.tum.cit.aet.hephaestus.work.contract.ItemReaders;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.List;
import java.util.Objects;
import java.util.Set;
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

    @Autowired
    private TogetherCalls together;

    @Autowired
    private ItemPlans plans;

    @Autowired
    private SessionItemReadRepository reads;

    @Autowired
    private SessionPersonRepository appearances;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private JdbcTemplate jdbc;

    private long ws;
    private long item;
    private String mentor;
    private String other;
    private String work;
    private String onWork;
    private String inPrivate;

    @BeforeEach
    void setUpPlan() {
        User author = persistUser("door-maya");
        Workspace workspace = createWorkspace("door", "Hephaestus", "door-org", AccountType.ORG, author);
        ws = workspace.getId();
        long maya = accountId(author);
        mentor = Sessions.mentor(ws, maya);
        other = Sessions.mentor(ws, accountId(persistUser("door-jonas")));
        item = newItem(ws, 7101);
        work = Sessions.work(item);
        String person = People.person(maya);
        onWork = new EntryKey(P1, person, Place.WORK).text();
        inPrivate = new EntryKey(P1, person, Place.PRIVATE).text();
        plans.reviewCompleted(
                ws,
                item,
                "review-1",
                "A",
                List.of(new Result(P1, List.of(person), true, false, false, null, List.of("nightly"))));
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
        assertThat(call(mentor, "inbox", "{'session':'%s'}", mentor).path("news"))
                .hasSize(1);
    }

    @Test
    void shouldRefuseTheMentorOfAPersonWhoseRemovalStarted() {
        jdbc.update(
                "UPDATE account SET status='DELETING', deleted_at=now() WHERE id=?",
                Long.valueOf(mentor.split("/")[1]));

        assertThatThrownBy(() -> call(
                        mentor, "read", "{'session':'%s','messages':[],'items':[{'item':'%d','n':1}]}", mentor, item))
                .isInstanceOf(SecurityException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM session_item_read WHERE session=?", Long.class, mentor))
                .isZero();
    }

    @Test
    void shouldRefuseASessionThatIsNotOnTheItemOrNamesAnother() {
        String matter = "{'session':'%s','matter':{'kind':'item','id':'%d'}}";

        assertThat(call(mentor, "look", matter, mentor, item).path("item").path("entries"))
                .hasSize(2);
        assertThatThrownBy(() -> call(other, "look", matter, other, item)).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> call(other, "look", matter, mentor, item)).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> call(work, "quiet", "{'key':'q','mentor':'%s'}", work))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void shouldTakeAPointAndFreeItWhenTheAnswerIsNotAboutIt() {
        assertThat(call(
                                mentor,
                                "take",
                                "{'item':'%d','mentor':'%s','token':'m1','entries':['%s']}",
                                item,
                                mentor,
                                inPrivate)
                        .path("ok")
                        .asBoolean())
                .isTrue();
        assertThat(entry(onWork).path("elsewhere").asBoolean()).isTrue();
        call(
                mentor,
                "spoken",
                "{'item':'%d','mentor':'%s','token':'m1','outcome':'said','text':'Hello.'}",
                item,
                mentor);

        assertThat(entry(inPrivate).path("state").asString()).isEqualTo("planned");
        assertThat(entry(onWork).path("state").asString()).isEqualTo("planned");
    }

    @Test
    void shouldTellAMentorNothingOfAnItemInAHiddenRepository() {
        String take = "{'item':'%d','mentor':'%s','token':'%s','entries':['%s']}";
        call(mentor, "take", take, item, mentor, "m1", inPrivate);

        ItemReaders readers = mock(ItemReaders.class);
        when(readers.hiddenFromContributions(ws, List.of(item))).thenReturn(Set.of(item));
        together = new Together(plans, reads, appearances, readers, json);

        assertThat(call(mentor, "inbox", "{'session':'%s'}", mentor).path("news"))
                .isEmpty();
        assertThatThrownBy(
                        () -> call(mentor, "look", "{'session':'%s','matter':{'kind':'item','id':'%d'}}", mentor, item))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> call(mentor, "take", take, item, mentor, "m2", inPrivate))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> call(
                        mentor,
                        "leave",
                        "{'item':'%d','by':'%s','entry':'%s','reason':'known'}",
                        item,
                        mentor,
                        inPrivate))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> call(
                        mentor,
                        "advise",
                        "{'key':'a1','item':'%d','mentor':'%s','kind':'wait','conversation':{'kind':'person'}}",
                        item,
                        mentor))
                .isInstanceOf(SecurityException.class);
        // The review of the work itself goes on, and the Mentor can free what it held.
        assertThat(call(work, "inbox", "{'session':'%s'}", work).path("news")).hasSize(1);
        call(mentor, "spoken", "{'item':'%d','mentor':'%s','token':'m1','outcome':'free'}", item, mentor);
        assertThat(entry(inPrivate).path("state").asString()).isEqualTo("planned");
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
        call(mentor, "quiet", "{'key':'q1','mentor':'%s','until':'2099-01-04'}", mentor);

        JsonNode person = call(
                work,
                "person",
                "{'session':'%s','item':'%d','person':'%s'}",
                work,
                item,
                EntryKey.parse(onWork).person());

        assertThat(person.path("quietUntil").asString()).isEqualTo("2099-01-04T00:00:00Z");
        assertThatThrownBy(() -> call(mentor, "quiet", "{'key':'q2','mentor':'%s','until':'soon'}", mentor))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseAnOperationThatIsNotBuilt() {
        assertThatThrownBy(() -> call(work, "start", "{}")).isInstanceOf(IllegalArgumentException.class);
    }

    private long newItem(long workspaceId, long sourceId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id) VALUES (?, 'scm.pull_request', ?) RETURNING id",
                Long.class,
                workspaceId,
                sourceId));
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
                ws, session, op, "key", json.readTree(request.formatted(values).replace('\'', '"')));
    }
}

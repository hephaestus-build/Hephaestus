package de.tum.cit.aet.hephaestus.context.queries.activity.overview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Person;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkActivityReader;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.WorkActivity.Group;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.WorkActivity.Row;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkCountsDTO.IncompleteToolDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.PersonKeys;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class WorkActivityTest {
    private static final Origin CHAT = Origin.connection(3, IntegrationKind.SLACK, "https://slack.com");
    private static final Origin CODE = Origin.connection(4, IntegrationKind.GITHUB, "https://github.com");
    private static final Instant FROM = Instant.parse("2026-12-14T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-12-28T00:00:00Z");
    private static final LocalDate START = LocalDate.parse("2026-12-21");
    private static final LocalDate END = LocalDate.parse("2026-12-28");
    private static final WorkActivity.Filter EVERYTHING = new WorkActivity.Filter(null, null, null);

    private final PersonKeys keys = mock();
    private final WorkTypes types = mock();

    private record Tool(IntegrationKind kind, List<WorkActivityReader.Event> events, Set<Origin> incomplete)
            implements WorkActivityReader {
        @Override
        public boolean covers(IntegrationKind tool) {
            return tool.equals(kind);
        }

        @Override
        public Found activity(long workspaceId, long accountId, Instant from, Instant to) {
            return new Found(events, incomplete);
        }
    }

    private WorkActivity.Found read(WorkActivity.Filter filter, WorkActivityReader... tools) {
        when(keys.standing(anyLong(), any(), anyLong()))
                .thenReturn(new PersonKeys.Standing(Map.of(), Set.of(66L), null));
        when(types.key(anyString())).thenAnswer(call -> call.getArgument(0));
        return new WorkActivity(List.of(tools), keys, types).read(1, 9, filter, FROM, TO);
    }

    private static Person person(String key, boolean automated, @Nullable Long account) {
        return new Person(key, CHAT.person(key, null, key, null), automated, account);
    }

    private static WorkActivityReader.Event event(Origin origin, long item, @Nullable Person actor, String at) {
        var ref = new ItemRef(
                1,
                item,
                new ItemKind(origin.equals(CHAT) ? "slack.thread" : "github.pull_request"),
                Long.valueOf(origin.sourceKey()));
        return new WorkActivityReader.Event(ref, origin, actor, "DID", Instant.parse(at));
    }

    private static List<Long> items(List<Row> rows) {
        return rows.stream().map(Row::itemId).toList();
    }

    @Test
    void shouldAnswerFromTheOtherToolsAndNameTheConnectionThatDidNotAnswer() {
        var chat = new Tool(IntegrationKind.SLACK, List.of(), Set.of(CHAT));
        var code = new Tool(
                IntegrationKind.GITHUB,
                List.of(event(CODE, 7, person("ada", false, null), "2026-12-22T09:00:00Z")),
                Set.of());

        var all = read(EVERYTHING, chat, code);
        assertThat(items(all.rows())).containsExactly(7L);
        assertThat(all.incomplete()).containsExactly(CHAT);

        // A question about one tool has no gap in another one.
        var pulls = Set.of(new WorkTypes.Type(IntegrationKind.GITHUB, new ItemKind("github.pull_request")));
        assertThat(read(new WorkActivity.Filter(pulls, null, null), chat, code).incomplete())
                .isEmpty();
    }

    @Test
    void shouldNameTheServerOfAnIncompleteToolOnlyToAReaderOfTwoServers() {
        var one = Origin.connection(1, IntegrationKind.GITLAB, "https://gitlab.one.test");
        var two = Origin.connection(2, IntegrationKind.GITLAB, "https://gitlab.two.test");
        var chat = Origin.connection(3, IntegrationKind.SLACK, null);

        assertThat(IncompleteToolDTO.of(Set.of(one, chat), Set.of(one, two, chat)))
                .containsExactlyInAnyOrder(
                        new IncompleteToolDTO(IntegrationKind.GITLAB, "gitlab.one.test"),
                        new IncompleteToolDTO(IntegrationKind.SLACK, null));
        // The second server is no server of this reader, so nothing tells them that there is one.
        assertThat(IncompleteToolDTO.of(Set.of(one, two), Set.of(one)))
                .containsExactly(new IncompleteToolDTO(IntegrationKind.GITLAB, null));
    }

    @Test
    void shouldShowNothingThatAHiddenPersonDid() {
        var chat = new Tool(
                IntegrationKind.SLACK,
                List.of(
                        event(CHAT, 5, person("hidden", false, 66L), "2026-12-22T09:00:00Z"),
                        event(CHAT, 6, null, "2026-12-22T10:00:00Z")),
                Set.of());

        assertThat(items(read(EVERYTHING, chat).rows())).containsExactly(6L);
    }

    @Test
    void shouldCountEachItemOnceAndKeepAToolThatWentQuiet() {
        var ada = person("ada", false, null);
        var machine = person("machine", true, null);
        var rows = read(
                        EVERYTHING,
                        new Tool(
                                IntegrationKind.SLACK,
                                List.of(
                                        event(CHAT, 5, ada, "2026-12-21T00:00:00Z"),
                                        event(CHAT, 5, ada, "2026-12-23T09:00:00Z"),
                                        event(CHAT, 6, machine, "2026-12-22T09:00:00Z"),
                                        event(CHAT, 6, null, "2026-12-27T23:59:59Z")),
                                Set.of()),
                        new Tool(
                                IntegrationKind.GITHUB, List.of(event(CODE, 7, ada, "2026-12-20T23:59:59Z")), Set.of()))
                .rows();

        assertThat(WorkActivity.groups(rows, List.of("type"), START, END, true))
                .extracting(group -> group.by().get("type"), Group::count, Group::before)
                .containsExactly(tuple("SLACK:slack.thread", 2, 0), tuple("GITHUB:github.pull_request", 0, 1));
        assertThat(WorkActivity.groups(rows, List.of("type"), START, END, true))
                .extracting(Group::at)
                // A quiet tool keeps the time of its last activity.
                .containsExactly(Instant.parse("2026-12-27T23:59:59Z"), Instant.parse("2026-12-20T23:59:59Z"));
        assertThat(WorkActivity.groups(rows, List.of("person"), START, END, false))
                .extracting(group -> group.by().get("person"), Group::count, Group::automated)
                // The event without a name is in no person's group.
                .containsExactly(tuple("ada", 1, false), tuple("machine", 1, true));
        assertThat(WorkActivity.latest(rows))
                .extracting(WorkActivity.Latest::itemId)
                .containsExactly(6L, 5L, 7L);
    }

    @Test
    void shouldGiveEveryWeekOfThePeriodAlsoTheWeekWithoutWork() {
        var ada = person("ada", false, null);
        var rows = read(
                        EVERYTHING,
                        new Tool(
                                IntegrationKind.SLACK,
                                List.of(
                                        // Before the period, in the week in which it begins.
                                        event(CHAT, 4, ada, "2026-12-08T09:00:00Z"),
                                        event(CHAT, 5, ada, "2026-12-09T09:00:00Z"),
                                        event(CHAT, 5, ada, "2026-12-10T09:00:00Z"),
                                        event(CHAT, 5, ada, "2026-12-21T09:00:00Z"),
                                        event(CHAT, 6, ada, "2026-12-22T09:00:00Z")),
                                Set.of()))
                .rows();

        // Wednesday to Tuesday: three weeks, of which the first and the last are not whole.
        assertThat(WorkActivity.groups(
                        rows, List.of("person"), LocalDate.parse("2026-12-09"), LocalDate.parse("2026-12-23"), true))
                .singleElement()
                .satisfies(group -> {
                    assertThat(group.weeks()).containsExactly(1, 0, 2);
                    assertThat(group.count()).isEqualTo(2);
                    assertThat(group.before()).isEqualTo(1);
                });
    }
}

package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

/**
 * What the API of work promises for each tool: the shared addresses and the tool's own ones answer the same reader with
 * the same work, and tell nobody else that it exists. {@link RegisteredRolesIntegrationTest} fails for a registered
 * tool without a suite.
 */
public abstract class ToolWorkContract extends AbstractWorkspaceIntegrationTest {
    /** The gap of a tool whose types are not in the list of tools. */
    protected static final String TYPES = "/tools";
    /** The gap of a tool whose activity is not counted. */
    protected static final String COUNTS = "/work/counts";

    @Autowired
    private WebTestClient http;

    /**
     * One type of work that the tool has.
     *
     * @param key such as {@code github.pull_request}
     * @param list the tool's own address of such work
     * @param stored whether work of this type is counted as it is now, and not only by its activity
     */
    public record Type(String key, String list, boolean stored) {}

    /**
     * What the work of a tool lies in, by the tool's own word.
     *
     * @param list the address of those that the reader can see
     * @param filter the key that narrows the tool's own lists
     * @param pointer the field of a row that names it
     */
    public record Noun(String list, String filter, String pointer) {}

    /**
     * @param stranger an account of another member, who also has an account in the tool and cannot open the work there
     * @param items the id of the one item of each type, by the key of the type
     */
    public record Work(String workspace, long reader, long stranger, Map<String, String> items) {}

    protected abstract IntegrationKind kind();

    protected abstract List<Type> types();

    /** Null if nothing holds the work of this tool, as with a board that a member submits. */
    protected abstract @Nullable Noun noun();

    /** Stores one item of each type, active in the last days, that the reader can open in the tool. */
    protected abstract Work prepare();

    /** The addresses that the tool still lacks. The suite fails when one of them answers, so a gap cannot outlive it. */
    protected abstract Set<String> missing();

    @Test
    void shouldGiveTheWorkToItsReaderAndNoTraceOfItToAnotherMember() {
        var work = prepare();
        for (var type : types()) {
            var item = Objects.requireNonNull(work.items().get(type.key()));
            var list = "/work/items?tool=" + tool() + "&type=" + type.key();
            assertThat(ids(read(work, work.reader(), list)))
                    .as("the shared list of %s", type.key())
                    .containsExactly(item);
            assertThat(read(work, work.reader(), list).at("/content/0/type").asString())
                    .isEqualTo(type.key());
            assertThat(ids(read(work, work.stranger(), list))).isEmpty();

            var opened = (missing().contains(type.list()) ? "/work/items" : type.list()) + "/" + item;
            read(work, work.reader(), opened);
            status(work, work.stranger(), opened, HttpStatus.NOT_FOUND);
            for (var question : questions(type)) {
                var counts = read(work, work.stranger(), "/work/counts?" + question);
                assertThat(counts.at("/total/count").asInt(0)).isZero();
                assertThat(counts.path("groups"))
                        .allSatisfy(group ->
                                assertThat(group.path("count").asInt(0)).isZero())
                        .allSatisfy(group -> assertThat(group.path("latest")).isEmpty());
            }
        }
    }

    @Test
    void shouldListAsManyItemsAsEachNumberSays() {
        var work = prepare();
        for (var type : types()) {
            for (var question : questions(type)) {
                var counts = read(work, work.reader(), "/work/counts?" + question);
                if (missing().contains(COUNTS)) {
                    assertThat(counts.has("total"))
                            .as("%s has numbers: remove the gap", type.key())
                            .isFalse();
                    continue;
                }
                assertThat(counts.at("/total/count").asInt()).as(question).isEqualTo(1);
                assertLists(work, counts.path("total"));
                // A tool does not always say who acted, so only the groups by person can be empty.
                if (!question.endsWith("by=person"))
                    assertThat(counts.path("groups")).as(question).isNotEmpty();
                counts.path("groups").forEach(group -> {
                    if (group.has("count")) assertLists(work, group);
                });
            }
        }
    }

    @Test
    void shouldRefuseWhatItDoesNotKnowInsteadOfAWiderAnswer() {
        var work = prepare();
        for (var address : List.of("/work/items", "/work/counts")) {
            for (var type : types()) {
                for (var unknown : List.of("place=1", "container=1", "kind=1", "status=nothing", "tool=nothing"))
                    status(
                            work,
                            work.reader(),
                            address + "?type=" + type.key() + "&" + unknown,
                            HttpStatus.BAD_REQUEST);
            }
            var unknownType = address + "?type=" + tool() + ".nothing";
            status(work, work.reader(), unknownType, HttpStatus.BAD_REQUEST);
        }
        for (var type : types()) {
            if (!missing().contains(type.list()))
                status(work, work.reader(), type.list() + "?place=1", HttpStatus.BAD_REQUEST);
        }
    }

    @Test
    void shouldHaveTheSameWorkAtTheAddressesOfTheTool() {
        var work = prepare();
        for (var address : missing()) {
            if (address.startsWith("/work/" + tool() + "/")) status(work, work.reader(), address, HttpStatus.NOT_FOUND);
        }
        for (var type : types()) {
            if (missing().contains(type.list())) continue;
            var item = Objects.requireNonNull(work.items().get(type.key()));
            assertThat(ids(read(work, work.reader(), type.list()))).containsExactly(item);
            assertThat(ids(read(work, work.stranger(), type.list()))).isEmpty();
        }
        if (!missing().contains(insights())) read(work, work.reader(), insights());
        var noun = noun();
        if (noun == null || missing().contains(noun.list())) return;
        var seen = read(work, work.reader(), noun.list());
        assertThat(seen).as(noun.list()).hasSize(1);
        assertThat(read(work, work.stranger(), noun.list())).isEmpty();
        var id = seen.at("/0/id").asString();
        for (var type : types()) {
            if (missing().contains(type.list())) continue;
            var narrowed = type.list() + "?" + noun.filter() + "=" + id;
            assertThat(read(work, work.reader(), narrowed)
                            .at("/content/0/" + noun.pointer())
                            .asString())
                    .isEqualTo(id);
            status(work, work.stranger(), narrowed, HttpStatus.NOT_FOUND);
            status(work, work.reader(), type.list() + "?" + noun.filter() + "=999999999999", HttpStatus.NOT_FOUND);
        }
    }

    @Test
    void shouldNameItsTypesInTheListOfTools() {
        var work = prepare();
        var tools = read(work, work.reader(), "/tools");
        assertThat(tools)
                .filteredOn(row -> row.path("key").asString().equalsIgnoreCase(tool()))
                .as("one row for %s", tool())
                .singleElement()
                .satisfies(row -> {
                    if (missing().contains(TYPES)) {
                        assertThat(row.has("types")).as("remove the gap").isFalse();
                        return;
                    }
                    assertThat(row.path("types"))
                            .extracting(type -> type.path("key").asString())
                            .containsExactlyInAnyOrderElementsOf(
                                    types().stream().map(Type::key).toList());
                });
    }

    protected final String tool() {
        return kind().path();
    }

    private String insights() {
        return "/work/" + tool() + "/insights";
    }

    /** Each way to count one type: as it is now if the tool's work is stored, and by the activity of the last days. */
    private static List<String> questions(Type type) {
        var today = LocalDate.now(ZoneOffset.UTC);
        var asked = "type=" + type.key();
        if (type.stored()) return List.of(asked + "&by=status", asked + "&by=person");
        var active = asked + "&of=activity&from=" + today.minusDays(20) + "&to=" + today.plusDays(1);
        return List.of(active + "&by=type", active + "&by=person", active + "&by=week");
    }

    private void assertLists(Work work, JsonNode number) {
        var query = number.path("query").asString();
        assertThat(ids(read(work, work.reader(), "/work/items?" + query)))
                .as(query)
                .hasSize(number.path("count").asInt());
    }

    private static List<String> ids(JsonNode page) {
        assertThat(page.path("content").isArray()).isTrue();
        return page.path("content")
                .valueStream()
                .map(row -> row.path("id").asString())
                .toList();
    }

    private JsonNode read(Work work, long account, String path) {
        return Objects.requireNonNull(status(work, account, path, HttpStatus.OK)
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec status(Work work, long account, String path, HttpStatus status) {
        return http.get()
                .uri("/workspaces/" + work.workspace() + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isEqualTo(status);
    }
}

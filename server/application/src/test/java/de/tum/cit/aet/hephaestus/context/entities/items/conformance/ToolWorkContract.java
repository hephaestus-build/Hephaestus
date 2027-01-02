package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders.Purpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.RunOpens;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanFactory;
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
    /** The gap of a tool whose activity is not counted. */
    protected static final String COUNTS = "/work/counts";

    @Autowired
    private WebTestClient http;

    @Autowired
    private WorkReads reads;

    @Autowired
    private BeanFactory beans;

    @Autowired
    private ItemDescriptorRegistry descriptors;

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

    /**
     * Words that the stranger wrote in the tool, and that the reader can open there.
     *
     * @param part the parts that show the words, such as the comments of an item
     */
    public record Said(Work work, long connection, Address part, String words) {}

    protected abstract IntegrationKind kind();

    protected abstract List<Type> types();

    /** Null if nothing holds the work of this tool, as with a board that a member submits. */
    protected abstract @Nullable Noun noun();

    /** Stores one item of each type, active in the last days, that the reader can open in the tool. */
    protected abstract Work prepare();

    /** Stores {@link #prepare() the work}, with words in it by the stranger. */
    protected abstract Said said();

    /**
     * Whether the tool shows the words of a person who chose No AI on the pages of Hephaestus. Outline and Slack leave
     * them out of every read, before anybody asks who reads.
     */
    protected boolean showsPeopleWhoChoseNoAi() {
        return true;
    }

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

    /** A model gets words in three ways: it opens a part, it searches one, or it opens what an earlier read stored. */
    @Test
    void shouldGiveNoModelTheWordsOfAPersonWhoChoseNoAi() {
        var said = said();
        long workspace = fixtureSql.read(jdbc -> Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM workspace WHERE slug = ?",
                Long.class,
                said.work().workspace())));
        fixtureSql.write(jdbc -> jdbc.update("UPDATE workspace SET practices_enabled = TRUE WHERE id = ?", workspace));
        choose(said.work().reader(), "CLOUD");
        choose(said.work().stranger(), "CLOUD");

        var stored = inWorkspace(workspace, () -> {
            var read = reading(workspace, said);
            var opened = reads.open(read, said.part());
            assertThat(opened).isInstanceOf(WorkReads.Opened.class);
            assertThat(words(opened)).contains(said.words());
            assertThat(matches(read, said)).isNotEmpty();
            return ((WorkReads.Opened) opened).reference();
        });

        choose(said.work().stranger(), "NO_AI");
        inWorkspace(workspace, () -> {
            var read = reading(workspace, said);
            assertThat(words(read.reader().open(said.part()))).doesNotContain(said.words());
            assertThat(matches(read, said)).isEmpty();
            for (var again : List.of(
                    reads.open(read, said.part()), reads.open(read, stored.address()), reads.open(read, stored))) {
                assertThat(words(again)).doesNotContain(said.words());
                // The answer says that something is missing, so a model does not take the rest for the whole.
                if (again instanceof WorkReads.Opened opened)
                    assertThat(opened.gap()).isPresent();
            }
            var page = reads.bind(workspace, said.connection(), said.work().reader(), Purpose.VIEW);
            assertThat(words(page.open(said.part())).contains(said.words())).isEqualTo(showsPeopleWhoChoseNoAi());
            return null;
        });

        choose(said.work().stranger(), "CLOUD");
        inWorkspace(workspace, () -> {
            assertThat(words(reads.open(reading(workspace, said), said.part()))).contains(said.words());
            return null;
        });
    }

    /** A Check can rest on the fields of the item alone, so an open of the item counts as a read of their source. */
    @Test
    void shouldCountAnOpenOfTheItemAsAReadOfItsFields() {
        var said = said();
        long workspace = fixtureSql.read(jdbc -> Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM workspace WHERE slug = ?",
                Long.class,
                said.work().workspace())));
        fixtureSql.write(jdbc -> jdbc.update("UPDATE workspace SET practices_enabled = TRUE WHERE id = ?", workspace));
        choose(said.work().reader(), "CLOUD");
        choose(said.work().stranger(), "CLOUD");
        var item = Address.item(said.part().kind(), said.part().item());

        var sources = inWorkspace(workspace, () -> {
            var opened = reads.open(reading(workspace, said), item);
            assertThat(opened).isInstanceOf(WorkReads.Opened.class);
            var version =
                    ((WorkReads.Opened) opened).reference().address().version().orElseThrow();
            return RunOpens.sourcesOfItem(beans, workspace, said.work().reader(), item.item(), version);
        });

        assertThat(sources)
                .isNotEmpty()
                .allMatch(
                        source -> descriptors.isSourceUsePermitted(source, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW));
    }

    private void choose(long account, String choice) {
        fixtureSql.write(jdbc ->
                jdbc.update("UPDATE account SET ai_choice = ?, ai_choice_at = now() WHERE id = ?", choice, account));
    }

    private <T> T inWorkspace(long workspace, Supplier<T> work) {
        return fixtureSql
                .first()
                .bind()
                .call(() -> OrganizationJobs.workspace(workspace).call(work::get));
    }

    private WorkReads.Read reading(long workspace, Said said) {
        var reader = reads.bind(workspace, said.connection(), said.work().reader(), Purpose.PERSONAL);
        return new WorkReads.Read(reader, UUID.randomUUID(), WorkReads.Owner.TRACE);
    }

    private List<Address> matches(WorkReads.Read read, Said said) {
        return reads.search(read, new Search(said.part(), said.words(), new Page(0, 10)))
                .items();
    }

    private static String words(Object answer) {
        var content = switch (answer) {
            case Content open -> open.value().parts();
            case WorkReads.Opened opened -> opened.content().parts();
            default -> List.<ItemContent.Part>of();
        };
        return content.stream().map(ItemContent.Part::content).collect(Collectors.joining("\n"));
    }

    @Test
    void shouldNameItsTypesInTheListOfTools() {
        var work = prepare();
        var tools = read(work, work.reader(), "/tools");
        assertThat(tools)
                .filteredOn(row -> row.path("key").asString().equalsIgnoreCase(tool()))
                .as("one row for %s", tool())
                .singleElement()
                // A tool also names its reviews, files and repositories, which practices use and no list has as items.
                .satisfies(row -> assertThat(row.path("types"))
                        .extracting(type -> type.path("key").asString())
                        .containsAll(types().stream().map(Type::key).toList()));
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
                // A row says what every tool says of its work beside its own fields, or in one part.
                .map(row -> row.path("work").isObject() ? row.path("work") : row)
                .map(work -> work.path("id").asString())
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

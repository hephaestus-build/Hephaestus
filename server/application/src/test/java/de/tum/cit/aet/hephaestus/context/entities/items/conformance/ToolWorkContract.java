package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders.Purpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Follow;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ReadingContract;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.RunOpens;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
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

    private static final Page LIST = new Page(0, 50);

    @Autowired
    private WebTestClient http;

    @Autowired
    protected WorkReads reads;

    @Autowired
    private IntegrationManifestRegistry manifests;

    @Autowired
    private WorkspaceRepository workspaces;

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

    /**
     * Work that together has each part type, each role and each form of location that the tool declares.
     *
     * @param addresses the items, and each part that no list of its item names, such as a view of a project
     */
    public record Whole(Work work, long connection, List<Address> addresses) {}

    protected abstract IntegrationKind kind();

    protected abstract List<Type> types();

    /** Null if nothing holds the work of this tool, as with a board that a member submits. */
    protected abstract @Nullable Noun noun();

    /** Stores one item of each type, active in the last days, that the reader can open in the tool. */
    protected abstract Work prepare();

    /** Stores {@link #prepare() the work}, with words in it by the stranger. */
    protected abstract Said said();

    protected abstract Whole whole();

    /**
     * Whether the tool shows the words of a person who chose No AI on the pages of Hephaestus. Outline and Slack leave
     * them out of every read, before anybody asks who reads.
     */
    protected boolean showsPeopleWhoChoseNoAi() {
        return true;
    }

    /** Connects the same server of the tool to the workspace, and selects nothing there. Gives the id of the connection. */
    protected OptionalLong connectAgain(Workspace workspace) {
        return OptionalLong.empty();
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

    /** One person can be in two workspaces. What they can open in one of them has no trace in the other one. */
    @Test
    void shouldTellNothingOfTheWorkInAnotherWorkspaceOfTheSameReader() {
        var said = said();
        var work = said.work();
        long workspace = workspaceId(work);
        allowAi(workspace, work);
        var item = Address.item(said.part().kind(), said.part().item());
        var stored = inWorkspace(workspace, () -> {
            var read = reading(workspace, said.connection(), work);
            return List.of(kept(read, item).reference(), kept(read, said.part()).reference());
        });

        var there = new Work(work.workspace() + "-second", work.reader(), work.stranger(), work.items());
        var second = secondWorkspace(there.reader(), there.workspace());
        long elsewhere = workspaceId(there);
        allowAi(elsewhere, there);
        var connection = connectAgain(second);

        for (var type : types()) {
            var id = work.items().get(type.key());
            var list = "/work/items?tool=" + tool() + "&type=" + type.key();
            assertThat(ids(read(there, there.reader(), list))).as(list).isEmpty();
            status(there, there.reader(), "/work/items/" + id, HttpStatus.NOT_FOUND);
            status(there, there.reader(), "/work/items/" + id + "/history", HttpStatus.NOT_FOUND);
            for (var question : questions(type))
                assertThat(read(there, there.reader(), "/work/counts?" + question)
                                .at("/total/count")
                                .asInt(0))
                        .as(question)
                        .isZero();
        }
        inWorkspace(elsewhere, () -> {
            for (var purpose : Purpose.values())
                assertThatThrownBy(() -> reads.bind(elsewhere, said.connection(), there.reader(), purpose))
                        .as("the connection of the first workspace for %s", purpose)
                        .isInstanceOf(SecurityException.class);
            if (connection.isEmpty()) return null;
            var read = reading(elsewhere, connection.getAsLong(), there);
            var refused = new WorkReads.Unread(Gap.REFUSED);
            for (var reference : stored) {
                assertThat(reads.open(read, reference.address())).isEqualTo(refused);
                assertThat(reads.open(read, reference)).isEqualTo(refused);
            }
            assertThat(reads.history(read, asked(item, null))).isEqualTo(refused);
            assertThat(matches(read, new Said(there, connection.getAsLong(), said.part(), said.words())))
                    .isEmpty();
            return null;
        });
    }

    private Workspace secondWorkspace(long member, String slug) {
        var workspace = WorkspaceTestFixtures.saveWithSettings(
                workspaces, fixtureSql, Workspace.create(slug, "Second", slug, AccountType.ORG));
        fixtureSql.write(
                jdbc -> workspaceMembershipService.createMembership(workspace, member, Membership.WorkspaceRole.OWNER));
        return workspace;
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
        long workspace = workspaceId(said.work());
        allowAi(workspace, said.work());

        var stored = inWorkspace(workspace, () -> {
            var read = reading(workspace, said.connection(), said.work());
            var opened = reads.open(read, said.part());
            assertThat(opened).isInstanceOf(WorkReads.Opened.class);
            assertThat(words(opened)).contains(said.words());
            assertThat(matches(read, said)).isNotEmpty();
            return ((WorkReads.Opened) opened).reference();
        });

        choose(said.work().stranger(), "NO_AI");
        inWorkspace(workspace, () -> {
            var read = reading(workspace, said.connection(), said.work());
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
            assertThat(words(reads.open(reading(workspace, said.connection(), said.work()), said.part())))
                    .contains(said.words());
            return null;
        });
    }

    /** A Check can rest on the fields of the item alone, so an open of the item counts as a read of their source. */
    @Test
    void shouldCountAnOpenOfTheItemAsAReadOfItsFields() {
        var said = said();
        long workspace = workspaceId(said.work());
        allowAi(workspace, said.work());
        var item = Address.item(said.part().kind(), said.part().item());

        var sources = inWorkspace(workspace, () -> {
            var opened = reads.open(reading(workspace, said.connection(), said.work()), item);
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

    /** What a reader got of the work of one kind. */
    private record Seen(Set<String> roles, Map<PartType, Set<Location.Form>> parts) {}

    /**
     * A part type, a role or a form of location that the tool declares and does not give fails here. A reader can store
     * each address that open, search and follow give, and the stored reference opens the same content again.
     */
    @Test
    void shouldGiveAllThatTheToolDeclaresAndOpenItAgainFromItsReference() {
        var whole = whole();
        long workspace = workspaceId(whole.work());
        allowAi(workspace, whole.work());
        var manifest = manifests.manifestFor(kind()).orElseThrow();
        var seen = new HashMap<String, Seen>();
        inWorkspace(workspace, () -> {
            var read = reading(workspace, whole.connection(), whole.work());
            for (var address : whole.addresses()) {
                var declared = Objects.requireNonNull(manifest.kinds().get(address.kind()));
                var found = seen.computeIfAbsent(address.kind(), _ -> new Seen(new HashSet<>(), new HashMap<>()));
                for (var part :
                        address.partType().isPresent() ? List.of(address) : item(read, address, declared, found))
                    part(read, part, declared, found);
            }
            return null;
        });
        manifest.kinds().forEach((name, declared) -> {
            // A member sends such work, so no connection reads it.
            if (manifest.submittedKinds().contains(new ItemKind(name))) return;
            var found = seen.get(name);
            assertThat(found).as("work of the kind %s", name).isNotNull();
            if (found == null) return;
            assertThat(found.roles()).as("the roles of %s", name).containsExactlyInAnyOrderElementsOf(declared.roles());
            var places = new HashMap<PartType, Set<Location.Form>>();
            declared.parts().forEach((type, part) -> places.put(type, part.locations()));
            assertThat(found.parts())
                    .as("the parts of %s with the locations to cite them by", name)
                    .isEqualTo(places);
        });
    }

    /** Opens the item and follows each of its relations. Gives the address of each part that it lists. */
    private List<Address> item(WorkReads.Read read, Address item, Kind declared, Seen found) {
        kept(read, item).content().people().forEach(person -> found.roles().add(person.role()));
        for (var relation : declared.relations().keySet())
            for (boolean incoming : List.of(true, false))
                for (var other : reads.follow(read, new Follow(item, relation, incoming, LIST))
                        .items()) kept(read, other.address());
        var parts = new LinkedHashSet<Address>();
        ReadingContract.item(read.reader(), item)
                .values()
                .forEach(listed -> listed.forEach(part -> parts.add(item.part(part.ref()))));
        for (var type : declared.parts().keySet())
            reads.search(read, new Search(item.parts(type), "", LIST)).items().forEach(hit -> parts.add(hit.now()));
        return List.copyOf(parts);
    }

    /** Opens one part, finds it by its last word, and opens it at a location of each declared form. */
    private void part(WorkReads.Read read, Address address, Kind declared, Seen found) {
        var type = address.partType().orElseThrow();
        var part = kept(read, address).content().parts().getFirst();
        var places = found.parts().computeIfAbsent(type, _ -> EnumSet.noneOf(Location.Form.class));
        var words = part.content().strip().split("\\s+", -1);
        var word = words[words.length - 1];
        for (var form : Objects.requireNonNull(declared.parts().get(type)).locations()) {
            var location = switch (form) {
                case LINES -> word.isEmpty() ? Optional.<Location>empty() : part.find(word);
                case TEXT -> word.isEmpty() ? Optional.<Location>empty() : Optional.of(Location.text(word));
                case REGION -> Optional.of(Location.region(0, 0, 10, 10));
                case CELL -> Optional.of(Location.cell(1, 1));
            };
            if (location.isEmpty()) continue;
            assertThat(location.orElseThrow().forms()).containsExactly(form);
            kept(read, address.at(location.orElseThrow()));
            places.add(form);
        }
        if (word.isEmpty() || !places.contains(Location.Form.TEXT)) return;
        var hits = reads.search(read, new Search(address, word, LIST)).items();
        assertThat(hits).as("%s is found by its words", type.wire()).isNotEmpty();
        hits.forEach(hit -> kept(read, hit));
    }

    /** What was opened at the address. Its stored reference opens the same. */
    private WorkReads.Opened kept(WorkReads.Read read, Address address) {
        var at = address.kind() + " " + address.partType().map(PartType::wire).orElse("");
        var opened = reads.open(read, address);
        assertThat(opened).as("opened %s", at).isInstanceOf(WorkReads.Opened.class);
        var first = (WorkReads.Opened) opened;
        assertThat(reads.open(read, first.reference()))
                .as("the stored reference to %s", at)
                .isInstanceOfSatisfying(
                        WorkReads.Opened.class,
                        again -> assertThat(again.content()).isEqualTo(first.content()));
        return first;
    }

    /** What happened to an item is open to whom the item is open, and a model gets nothing that a No AI person did. */
    @Test
    void shouldTellWhatHappenedOnlyToAReaderOfTheItem() {
        var said = said();
        long workspace = workspaceId(said.work());
        allowAi(workspace, said.work());
        var item = Address.item(said.part().kind(), said.part().item());
        var name = manifests.kind(new ItemKind(item.kind())).orElseThrow().events().keySet().stream()
                .filter(event -> !event.ours())
                .sorted()
                .findFirst()
                .orElseThrow();
        long person = inWorkspace(workspace, () -> toolUser(said));
        var happened = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        inWorkspace(workspace, () -> {
            event(workspace, item, name.wire(), "by-nobody", happened, null, null);
            event(workspace, item, name.wire(), "by-the-person", happened.plusSeconds(1), person, null);
            event(workspace, item, name.wire(), "to-the-person", happened.plusSeconds(2), null, person);
            return null;
        });

        inWorkspace(workspace, () -> {
            var read = reading(workspace, said.connection(), said.work());
            assertThat(versions(read, item, null)).startsWith("to-the-person", "by-the-person", "by-nobody");
            // An answer without an event says from when on Hephaestus would know of one.
            assertThat(reads.history(read, asked(item, Instant.now())))
                    .isInstanceOfSatisfying(WorkReads.Events.class, none -> {
                        assertThat(none.events()).isEmpty();
                        assertThat(none.since()).isEqualTo(followedSince(said));
                    });
            assertThat(versions(read, item, happened.plusSeconds(1))).containsExactly("to-the-person");
            var events = (WorkReads.Events) reads.history(read, asked(item, happened));
            assertThat(events.events()).allSatisfy(event -> {
                assertThat(event.name()).isEqualTo(name.wire());
                assertThat(event.people()).hasSize(1);
            });
            // Another member gets what happened if the tool opens the item to them, and no trace of it otherwise.
            var other = new WorkReads.Read(
                    reads.bind(workspace, said.connection(), said.work().stranger(), Purpose.PERSONAL),
                    UUID.randomUUID(),
                    WorkReads.Owner.TRACE);
            if (reads.open(other, item) instanceof WorkReads.Opened)
                assertThat(reads.history(other, asked(item, null))).isInstanceOf(WorkReads.Events.class);
            else assertThat(reads.history(other, asked(item, null))).isEqualTo(new WorkReads.Unread(Gap.REFUSED));
            return null;
        });

        choose(said.work().stranger(), "NO_AI");
        inWorkspace(workspace, () -> {
            var read = reading(workspace, said.connection(), said.work());
            // When all words of an item are by this person, a model cannot open it, nor read what happened to it.
            if (reads.open(read, item) instanceof WorkReads.Opened)
                assertThat(versions(read, item, null))
                        .contains("by-nobody")
                        .doesNotContain("by-the-person", "to-the-person");
            else assertThat(reads.history(read, asked(item, null))).isEqualTo(new WorkReads.Unread(Gap.REFUSED));
            return null;
        });
    }

    private Instant followedSince(Said said) {
        return fixtureSql.read(jdbc -> Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT followed_since FROM item_connection WHERE connection_id = ? AND item_id = ?",
                        Timestamp.class,
                        said.connection(),
                        Long.parseLong(said.part().item())))
                .toInstant());
    }

    private static WorkReads.History asked(Address item, @Nullable Instant after) {
        return new WorkReads.History(item, Optional.ofNullable(after), Optional.empty(), new Page(0, 50));
    }

    private List<String> versions(WorkReads.Read read, Address item, @Nullable Instant after) {
        return ((WorkReads.Events) reads.history(read, asked(item, after)))
                .events().stream().map(event -> event.version().orElse("")).toList();
    }

    /** The stranger as the tool names them. A tool whose people are not synced has no such row before its first event. */
    private long toolUser(Said said) {
        return fixtureSql.read(jdbc -> Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO provider_user(server_id, provider_user_key, provider_team_id, name)
                SELECT i.server_id, i.provider_user_key, i.provider_team_id, 'Stranger' FROM identity i
                JOIN item_connection c ON c.server_id = i.server_id
                WHERE c.connection_id = ? AND c.item_id = ? AND i.account_id = ? AND i.disabled_at IS NULL
                ON CONFLICT (server_id, provider_user_key, provider_team_id) DO UPDATE SET name = excluded.name
                RETURNING id
                """,
                Long.class,
                said.connection(),
                Long.parseLong(said.part().item()),
                said.work().stranger())));
    }

    private void event(
            long workspace,
            Address item,
            String name,
            String version,
            Instant at,
            @Nullable Long by,
            @Nullable Long assigned) {
        var id = UUID.randomUUID();
        fixtureSql.write(jdbc -> {
            jdbc.update("""
                    INSERT INTO item_event(id, workspace_id, item_id, name, item_version, occurred_at, found_by, actor_user_id)
                    VALUES (?, ?, ?, ?, ?, ?, 'WEBHOOK', ?)
                    """, id, workspace, Long.parseLong(item.item()), name, version, Timestamp.from(at), by);
            if (assigned != null) jdbc.update("""
                        INSERT INTO item_event_change(workspace_id, event_id, n, field, side, user_id)
                        VALUES (?, ?, 1, 'assignee', 'NEW', ?)
                        """, workspace, id, assigned);
        });
    }

    protected final long workspaceId(Work work) {
        return fixtureSql.read(jdbc -> Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM workspace WHERE slug = ?", Long.class, work.workspace())));
    }

    /** A model may read the work of both members. */
    protected final void allowAi(long workspace, Work work) {
        fixtureSql.write(jdbc -> jdbc.update("UPDATE workspace SET practices_enabled = TRUE WHERE id = ?", workspace));
        choose(work.reader(), "CLOUD");
        choose(work.stranger(), "CLOUD");
    }

    protected final void choose(long account, String choice) {
        fixtureSql.write(jdbc ->
                jdbc.update("UPDATE account SET ai_choice = ?, ai_choice_at = now() WHERE id = ?", choice, account));
    }

    protected final <T> T inWorkspace(long workspace, Supplier<T> work) {
        return fixtureSql
                .first()
                .bind()
                .call(() -> OrganizationJobs.workspace(workspace).call(work::get));
    }

    private WorkReads.Read reading(long workspace, long connection, Work work) {
        var reader = reads.bind(workspace, connection, work.reader(), Purpose.PERSONAL);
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
                        .extracting(type -> type.path("kind").asString())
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

package de.tum.cit.aet.hephaestus.context.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders.Purpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Reader;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Request;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DeliveryId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.PartRef;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Declared;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Follow;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Help;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Located;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Matches;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Note;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.NotebookProvider;
import de.tum.cit.aet.hephaestus.context.entities.events.ItemHistory;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.Opened;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.Owner;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.Read;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.Reference;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.Unread;
import de.tum.cit.aet.hephaestus.context.evidence.WorkTools;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class ItemEvidenceTest {
    private static final Address ITEM = Address.item("notebook.note", "3");
    /** The text of the note: the parts of one type, without a key. */
    private static final Address ADDRESS = ITEM.parts(PartType.TEXT);

    private static final PartRef TEXT = PartRef.of(PartType.TEXT, "text");
    private final Map<String, ArtifactIndex.Stored> rows = new HashMap<>();
    private final ItemRelations relations = mock();
    private final ItemHistory history = mock();
    private final Map<String, List<JsonNode>> receipts = new HashMap<>();
    private final ArtifactRecords index = mock(ArtifactRecords.class);
    private final EvidenceObjects objects = spy(new InMemoryEvidenceObjects());
    private final PersonDataCopyFence fence = mock(PersonDataCopyFence.class);
    private final ItemReaders bindings = mock(ItemReaders.class);
    private final ItemEvidence evidence = new ItemEvidence(
            bindings, relations, history, index, fence, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), objects);
    private final NotebookProvider provider = spy(new NotebookProvider(new HashMap<>(Map.of(
            "3", new Note("3", "book", "author", "The @chosen words" + " ".repeat(1100), Instant.EPOCH, "v1", true)))));
    private long blocked = -1;
    private boolean crash;

    private Read read(long account, String purpose) {
        return read(account, purpose, mock());
    }

    private Read read(long account, String purpose, PersonAiChoices choices) {
        var grants = new ItemReads.Grants() {
            @Override
            public Reader check(Request request) {
                return new Reader(1, 2, account, "origin", new ConnectionVersion(1, 1), Set.of("author"));
            }

            @Override
            public Optional<Set<String>> liveRestriction(Reader reader, Request request) {
                return Optional.of(blocked == account ? Set.of() : Set.of("3"));
            }
        };
        return new Read(
                new PartReads<>(provider.integration(), grants, purpose, choices), UUID.randomUUID(), Owner.TRACE);
    }

    private void retain(UUID id) {
        rows.replaceAll((_, row) -> row.id().equals(id)
                ? new ArtifactIndex.Stored(row.id(), row.expiresAt(), row.state(), row.version(), row.metadata(), true)
                : row);
    }

    @BeforeEach
    void prepare() {
        when(fence.capture()).thenReturn(mock(PersonDataCopyFence.Lease.class));
        when(index.begin(eq(1L), anyString(), any(), any(), any()))
                .thenAnswer(call -> rows.putIfAbsent(
                                call.getArgument(1),
                                new ArtifactIndex.Stored(
                                        call.getArgument(2),
                                        call.getArgument(3),
                                        call.<ArtifactIndex.Metadata>getArgument(4)
                                                        .pin()
                                                        .has("ciphertext")
                                                ? "ready"
                                                : "pending",
                                        null,
                                        call.getArgument(4),
                                        false))
                        == null);
        when(index.publish(eq(1L), any(), anyString())).thenAnswer(call -> {
            if (crash) throw new IllegalStateException("lost reply");
            rows.replaceAll((_, row) ->
                    row.id().equals(call.getArgument(1)) && row.state().equals("pending")
                            ? new ArtifactIndex.Stored(
                                    row.id(), row.expiresAt(), "ready", call.getArgument(2), row.metadata(), false)
                            : row);
            return true;
        });
        when(index.requestFor(eq(1L), any()))
                .thenAnswer(call -> rows.entrySet().stream()
                        .filter(row -> row.getValue().id().equals(call.getArgument(1)))
                        .map(Map.Entry::getKey)
                        .findFirst());
        when(index.find(eq(1L), anyString()))
                .thenAnswer(call -> Optional.ofNullable(rows.get(call.<String>getArgument(1))));
        when(index.hold(eq(1L), any()))
                .thenAnswer(call -> rows.values().stream()
                        .anyMatch(row -> row.id().equals(call.getArgument(1))
                                && row.state().equals("ready")));
        doAnswer(call -> {
                    retain(call.getArgument(1));
                    var receipt = EvidenceService.JSON
                            .createObjectNode()
                            .put("object", call.<UUID>getArgument(1).toString());
                    receipt.set("address", call.<JsonNode>getArgument(5).path("address"));
                    var entries = receipts.computeIfAbsent(call.getArgument(4), _ -> new ArrayList<>());
                    if (!entries.contains(receipt)) entries.add(receipt);
                    return null;
                })
                .when(index)
                .recordRead(eq(1L), any(), anyString(), any(), anyString(), any(), any());
        when(index.previous(eq(1L), anyString(), any())).thenAnswer(call -> {
            var requested = call.<JsonNode>getArgument(2);
            return receipts.getOrDefault(call.<String>getArgument(1), List.of()).stream()
                    .filter(row -> {
                        // As the query does: the same address in each version.
                        var saved = (ObjectNode) row.required("address").deepCopy();
                        var asked = (ObjectNode) requested.deepCopy();
                        saved.remove("version");
                        asked.remove("version");
                        return saved.equals(asked);
                    })
                    .findFirst();
        });
        when(index.reads(eq(1L), anyString()))
                .thenAnswer(call -> List.copyOf(receipts.getOrDefault(call.<String>getArgument(1), List.of())));
    }

    @Test
    void attributesOnlyTheCurrentWorkspaceMemberAtTheExactPlace() throws IOException {
        var address = ADDRESS.at("v1");
        var writer = new PersonIdentity(5, "native", "team");
        var message = new ItemContent.Part(PartType.TEXT, "first", "edit", ItemContent.Format.TEXT, "Question")
                .by(writer, "Robin", Instant.EPOCH);
        var other = new ItemContent.Part(PartType.TEXT, "second", "v1", ItemContent.Format.TEXT, "Unknown");
        doReturn(Optional.of("visible")).when(provider).visibility(any(), eq(address));
        doReturn(new ItemParts.Content(new ItemContent("3", "v1", List.of(message, other)), Set.of(), Optional.empty()))
                .when(provider)
                .open(any(), eq(address));
        var items = mock(WorkItems.class);
        when(items.kinds(1, Set.of(3L))).thenReturn(Map.of(3L, "notebook.note"));
        var people = mock(PersonIdentityResolver.class);
        var members = mock(WorkspaceMemberships.class);
        when(people.accountFor(writer)).thenReturn(Optional.of(17L));
        when(members.activeRole(1, 17))
                .thenReturn(Optional.of(WorkspaceRole.MEMBER))
                .thenReturn(Optional.empty());
        var tools = new WorkTools(evidence, items, bindings, mock(), people, members, mock(), mock());
        var input =
                EvidenceService.JSON.createObjectNode().put("item", "item:3").put("partType", "text");
        var review = read(0, "review");
        var pin = new PinnedRead(input, "review", mock());
        var query = PartReceipt.query("open", input);
        var result = tools.invoke(review, List.of(address), "open", input);
        assertThat(result.at("/content/0/partKey").asString()).isEqualTo("first");
        assertThat(result.at("/content/0/writer/name").asString()).isEqualTo("Robin");
        assertThat(result.at("/content/1").has("writer")).isFalse();
        var proof = PartReceipt.answer(pin, query, result);
        assertThat(proof.at("/pages/0").has("author")).isFalse();
        assertThat(proof.at("/pages/0/writer/accountId").asString()).isEqualTo("17");
        assertThat(proof.at("/pages/0/path").asString()).isEqualTo("first");
        assertThat(proof.at("/pages/0/partType").asString()).isEqualTo("text");
        assertThat(proof.at("/pages/0/partKey").asString()).isEqualTo("first");
        assertThat(proof.at("/pages/0/text").asString()).isEqualTo("Question");
        assertThat(proof.at("/pages/0/plain").asString()).isEqualTo("Question");
        assertThat(proof.required("receipt").toString()).doesNotContain("native");
        assertThat(proof.at("/pages/0/writer/subject").asString()).isEqualTo("native");
        assertThat(proof.at("/pages/0/writer/teamId").asString()).isEqualTo("team");
        assertThat(proof.at("/pages/0/writer/name").asString()).isEqualTo("Robin");
        assertThat(proof.at("/pages/0/version").asString()).isEqualTo("edit");
        assertThat(proof.at("/pages/0/writer/time").asString()).isEqualTo(Instant.EPOCH.toString());
        assertThat(proof.at("/pages/1").has("author")).isFalse();
        var again = tools.invoke(review, List.of(address), "open", input);
        var revised = PartReceipt.answer(pin, query, again);
        assertThat(revised.at("/pages/0").has("author")).isFalse();
        assertThat(revised.at("/pages/0/writer/subject").asString()).isEqualTo("native");
        assertThat(revised.at("/pages/0/writer").has("accountId")).isFalse();
        assertThat(revised.at("/receipt/id")).isNotEqualTo(proof.at("/receipt/id"));
    }

    private static final PartRef FRAME = PartRef.of(PartType.ATTACHMENT, "frame");

    /** Note 3 with one picture. Call it before a reader is made: a reader keeps the kinds that it was made with. */
    private Address image() {
        var kind = Objects.requireNonNull(provider.kinds().get("notebook.note"));
        var types = new HashMap<>(kind.parts());
        types.put(PartType.ATTACHMENT, Declared.text("Read a picture of the note."));
        doReturn(Map.of("notebook.note", kind.withParts(types))).when(provider).kinds();
        var address = ITEM.part(FRAME).at("v1");
        var image = new ItemContent.Part(FRAME.partType(), FRAME.partKey(), "v1", ItemContent.Format.IMAGE, "Caption");
        doReturn(Optional.of("visible")).when(provider).visibility(any(), eq(address));
        doReturn(new ItemParts.Content(new ItemContent("3", "v1", List.of(image)), Set.of(), Optional.empty()))
                .when(provider)
                .open(any(), eq(address));
        return address;
    }

    @Test
    void opensTheSameVerifiedImageForAReviewAndASessionUntilAccessEnds() throws IOException {
        var address = image();
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 3, BufferedImage.TYPE_INT_RGB), "png", out);
        byte[] bytes = out.toByteArray();
        doReturn(new ItemParts.Image(bytes)).when(provider).image(any(), eq(address));
        assertThat(((Opened) evidence.open(read(0, "review"), address)).image()).isEmpty();
        var review = (Opened) evidence.picture(read(0, "review"), address);
        assertThat(review.image().orElseThrow().data()).isEqualTo(bytes);
        assertThat(review.verifies(FRAME, "Caption")).isTrue();
        var items = mock(WorkItems.class);
        when(items.kinds(1, Set.of(3L))).thenReturn(Map.of(3L, "notebook.note"));
        var tools = new WorkTools(evidence, items, bindings, mock(), mock(), mock(), mock(), mock());
        var input = EvidenceService.JSON
                .createObjectNode()
                .put("item", "item:3")
                .put("partType", "attachment")
                .put("partKey", "frame")
                .put("as", "picture");
        // The words and the picture of one part are two reads.
        assertThat(rows).hasSize(2);
        var picture = rows.values().stream()
                .filter(row -> row.id().equals(review.reference().object()))
                .findFirst()
                .orElseThrow();
        var identity = Objects.requireNonNull(picture.metadata())
                .pin()
                .required("identity")
                .asString();
        when(index.version(1, identity))
                .thenReturn(Optional.of(review.reference().object()));
        var session = read(3, "PERSONAL");
        var result = tools.invoke(session, List.of(address), "open", input);
        assertThat(result.path("evidence").asString())
                .isEqualTo(review.reference().object().toString());
        assertThat(result.at("/image/mimeType").asString()).isEqualTo("image/png");
        assertThat(result.at("/image/sha256").asString()).isEqualTo(CanonicalDigest.sha256Hex(bytes));
        assertThat(result.at("/image/data").asString())
                .isEqualTo(Base64.getEncoder().encodeToString(bytes));
        assertThat(rows).hasSize(2);
        // The few words are held in their row. The picture is an object with a version.
        assertThat(rows.values())
                .filteredOn(row -> row.id().equals(review.reference().object()))
                .singleElement()
                .satisfies(row -> assertThat(row.version()).isNotNull());
        var pin = new PinnedRead(input, "review", mock());
        var query = PartReceipt.query("open", input);
        var proof = PartReceipt.answer(pin, query, result);
        assertThat(proof.at("/pages/0/text").asString()).isEqualTo("Caption");
        var placeholder = (ObjectNode) result.deepCopy();
        placeholder.remove("image");
        assertThat(PartReceipt.answer(pin, query, placeholder).path("pages").isEmpty())
                .isTrue();
        verify(provider).image(any(), eq(address));
        doReturn(Optional.empty()).when(provider).visibility(any(), eq(address));
        assertThat(evidence.open(session, review.reference())).isEqualTo(new Unread(Gap.REFUSED));
    }

    @Test
    void refusesInvalidImagesAndRechecksAccessAfterFetch() throws IOException {
        var address = image();
        var read = read(3, "PERSONAL");
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "jpeg", out);
        var jpeg = out.toByteArray();
        assertThat(EvidenceImage.decode(jpeg).orElseThrow().mimeType()).isEqualTo("image/jpeg");
        doReturn(
                        Gap.REFUSED,
                        new ItemParts.Image(new byte[ItemParts.MAX_IMAGE_BYTES + 1]),
                        new ItemParts.Image(new byte[] {1, 2}),
                        new ItemParts.Image(Arrays.copyOf(jpeg, 13)))
                .when(provider)
                .image(any(), eq(address));
        for (var gap : List.of(Gap.REFUSED, Gap.TOO_LARGE, Gap.UNSUPPORTED, Gap.UNSUPPORTED))
            assertThat(evidence.picture(read, address)).isEqualTo(new Unread(gap));
        doAnswer(call -> {
                    doReturn(Optional.empty()).when(provider).visibility(any(), eq(address));
                    return new ItemParts.Image(jpeg);
                })
                .when(provider)
                .image(any(), eq(address));
        assertThat(evidence.picture(read, address)).isEqualTo(new Unread(Gap.REFUSED));
        assertThat(rows).isEmpty();
    }

    @Test
    void replayNeedsTheSameProjectionForTheViewerAndOriginalAudience() {
        var original = read(0, "REVIEW");
        var ref = ((Opened) evidence.open(original, ADDRESS)).reference();
        var inputs = Set.of(ref.object());
        var projection = EvidenceService.JSON
                .createObjectNode()
                .put("object", ref.object().toString())
                .put("connectionId", 2);
        projection.set("address", EvidenceService.JSON.valueToTree(ref.address()));
        projection.set(
                "identity",
                Objects.requireNonNull(rows.values().iterator().next().metadata())
                        .pin()
                        .required("identity"));
        when(index.projections(1, inputs)).thenReturn(List.of(projection));
        var viewer = read(3, "VIEW").reader();
        when(bindings.bind(1, 2, 3, Purpose.VIEW)).thenReturn(viewer);
        evidence.requireVisible(original, 3, inputs);
        for (long account : List.of(3L, 0L)) {
            blocked = account;
            assertThatThrownBy(() -> evidence.requireVisible(original, 3, inputs))
                    .isInstanceOf(SecurityException.class);
        }
        blocked = -1;
        projection.put("identity", "different");
        assertThatThrownBy(() -> evidence.requireVisible(original, 3, inputs)).isInstanceOf(SecurityException.class);
        when(index.projections(1, inputs)).thenReturn(List.of());
        assertThatThrownBy(() -> evidence.requireVisible(original, 3, inputs)).isInstanceOf(SecurityException.class);
    }

    @Test
    void refusesAnOldReferenceDuringTheGracePeriodButAllowsANewProviderRead() {
        var reader = read(3, "personal");
        var opened = (Opened) evidence.open(reader, ADDRESS);
        rows.replaceAll((_, row) ->
                new ArtifactIndex.Stored(row.id(), row.expiresAt(), row.state(), row.version(), row.metadata(), false));
        assertThat(evidence.open(reader, opened.reference())).isEqualTo(new Unread(Gap.REFUSED));
        assertThat(evidence.open(reader, ADDRESS)).isEqualTo(opened);
        verify(provider, times(2)).open(any(), eq(ADDRESS));
    }

    @Test
    void sharesOneObjectAcrossReadersButNeverTheirPermissions() {
        var workflow = read(0, "review");
        var shared = read(0, "shared");
        var personal = read(3, "personal");
        var opened = (Opened) evidence.open(workflow, ADDRESS);
        assertThat(opened.verifies(TEXT, "@chosen words")).isTrue();
        assertThat(opened.writers()).containsExactly(new PersonIdentity(1, "author", null));
        assertThat(opened.verifies(TEXT, "different words")).isFalse();
        assertThat(opened.verifies(PartRef.of(PartType.TEXT, "other"), "chosen words"))
                .isFalse();
        assertThat(evidence.open(shared, ADDRESS)).isEqualTo(opened);
        assertThat(evidence.open(personal, ADDRESS)).isEqualTo(opened);
        assertThat(receipts).hasSize(3);
        for (var read : List.of(workflow, shared, personal))
            assertThat(evidence.references(read)).containsExactly(opened.reference());
        verify(objects, times(1)).put(eq(1L), any(), any());
        blocked = 3;
        assertThat(evidence.open(personal, opened.reference())).isEqualTo(new Unread(Gap.REFUSED));
        assertThat(evidence.references(personal)).isEmpty();
        assertThat(evidence.open(workflow, opened.reference())).isEqualTo(opened);
        rows.replaceAll((_, row) -> new ArtifactIndex.Stored(row.id(), row.expiresAt(), "deleted", null, null, false));
        assertThat(evidence.open(shared, opened.reference())).isInstanceOf(Unread.class);
        assertThat(evidence.open(workflow, ADDRESS)).isInstanceOf(Unread.class);
    }

    /** A person chooses No AI after the first read, and takes the choice back. */
    @Test
    void anAnswerWithoutTheWordsOfAPersonIsAnExcerptAndNeverTheWhole() {
        var refusing = new PersonIdentity(1, "refusing", null);
        var own = new ItemContent.Part(PartType.TEXT, "first", "v1", ItemContent.Format.TEXT, "Question")
                .by(new PersonIdentity(1, "allowing", null), null, Instant.EPOCH);
        var theirs = new ItemContent.Part(PartType.TEXT, "second", "v1", ItemContent.Format.TEXT, "Answer")
                .by(refusing, null, Instant.EPOCH);
        doReturn(new ItemParts.Content(new ItemContent("3", "v1", List.of(own, theirs)), Set.of(), Optional.empty()))
                .when(provider)
                .open(any(), any());
        PersonAiChoices choices = mock();
        var review = read(0, "REVIEW", choices);
        var whole = (Opened) evidence.open(review, ADDRESS);
        assertThat(whole.gap()).isEmpty();

        when(choices.refusing(any())).thenReturn(Set.of(refusing));
        var rest = (Opened) evidence.open(review, whole.reference());
        assertThat(rest.content().parts()).extracting(ItemContent.Part::partKey).containsExactly("first");
        assertThat(rest.gap()).contains(Gap.INCOMPLETE);
        assertThat(rest.writers()).doesNotContain(refusing);
        assertThat(rest.reference()).isNotEqualTo(whole.reference());
        assertThat(rows.values())
                .as("only the excerpt is marked as one, so it never answers a request for the whole")
                .allSatisfy(row -> assertThat(Objects.requireNonNull(row.metadata())
                                .pin()
                                .path("excerpt")
                                .asBoolean(false))
                        .isEqualTo(row.id().equals(rest.reference().object())));

        when(choices.refusing(any())).thenReturn(Set.of());
        assertThat(evidence.open(review, whole.reference())).isEqualTo(whole);
    }

    /** A part can bring the parts inside it. They are no answer for it when its own author chose No AI. */
    @Test
    void aStoredPartWhoseAuthorChoseNoAiIsNotAnsweredByThePartsInsideIt() {
        var refusing = new PersonIdentity(1, "refusing", null);
        var asked = new ItemContent.Part(PartType.TEXT, "first", "v1", ItemContent.Format.TEXT, "Question")
                .by(refusing, null, Instant.EPOCH);
        var inside = new ItemContent.Part(PartType.TEXT, "second", "v1", ItemContent.Format.TEXT, "Answer")
                .by(new PersonIdentity(1, "allowing", null), null, Instant.EPOCH)
                .in(asked.ref());
        doReturn(new ItemParts.Content(new ItemContent("3", "v1", List.of(asked, inside)), Set.of(), Optional.empty()))
                .when(provider)
                .open(any(), any());
        PersonAiChoices choices = mock();
        var review = read(0, "REVIEW", choices);
        var whole = (Opened) evidence.open(review, ITEM.part(PartType.TEXT, "first"));
        assertThat(whole.content().parts()).hasSize(2);

        when(choices.refusing(any())).thenReturn(Set.of(refusing));
        assertThat(evidence.open(review, whole.reference())).isEqualTo(new Unread(Gap.REFUSED));
    }

    @Test
    void savedCaseOnlyReadsHeldPartsAndLinksEvenWhenTheProviderChanges() {
        var saved = new Read(read(3, "CASE").reader(), UUID.randomUUID(), Owner.CASE);
        var page = new Page(0, 25);
        var original = ADDRESS.at("v1");
        var query = new Follow(original, "mentions", false, page);
        var linked = new Read(bound(7, "9", "Design notes", "CASE", 3).reader(), saved.cause(), Owner.CASE);
        when(bindings.linked(saved.reader())).thenReturn(List.of(linked.reader()));
        var notes = Address.item("notebook.note", "9").parts(PartType.TEXT).at("v1");
        var links = new Matches(
                List.of(new Located(7, notes, List.of(TEXT), Map.of())),
                Optional.of(Gap.UNRESOLVED),
                Optional.empty(),
                Optional.empty());
        when(relations.follow(eq(saved.reader()), any())).thenReturn(links);
        evidence.saveCase(saved, "notebook.note", "3", "v1");
        provider.stored().put("3", new Note("3", "book", "author", "replacement", Instant.EPOCH, "v2", true));
        doReturn(Gap.UNAVAILABLE).when(provider).open(any(), any());
        when(relations.follow(eq(saved.reader()), any())).thenThrow(new AssertionError("Live relation read"));
        assertThat(evidence.follow(saved, query)).isEqualTo(links);
        assertThat(((Opened) evidence.open(linked, notes))
                        .content()
                        .parts()
                        .getFirst()
                        .content())
                .isEqualTo("Design notes");
        unavailable.add(7L);
        assertThatThrownBy(() -> evidence.follow(saved, query)).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> evidence.open(linked, notes)).isInstanceOf(SecurityException.class);
        unavailable.clear();
        assertThat(evidence.follow(saved, new Follow(original, "unknown", false, page))
                        .items())
                .isEmpty();
        var opened = (Opened) evidence.open(saved, ADDRESS);
        assertThat(opened.content().version()).isEqualTo("v1");
        assertThat(opened.content().parts().getFirst().content()).contains("@chosen");
        assertThat(evidence.open(saved, ITEM.part(PartType.TEXT, "new"))).isEqualTo(new Unread(Gap.UNAVAILABLE));
        // A search answers with parts, so the list of the type itself is no match.
        assertThat(evidence.search(saved, new Search(original, "chosen", page)).items())
                .containsExactly(original.part(TEXT));
        assertThat(evidence.search(saved, new Search(original, "replacement", page))
                        .items())
                .isEmpty();
        blocked = 3;
        assertThatThrownBy(() -> evidence.follow(saved, query)).isInstanceOf(SecurityException.class);
        assertThat(evidence.open(saved, opened.reference())).isEqualTo(new Unread(Gap.REFUSED));
    }

    @Test
    void keepsTheOriginalAfterAForcePushWithAnEmptyMirrorAndAnOfflineProviderOnDay31() {
        var trace = read(0, "REVIEW");
        var work = new Read(trace.reader(), UUID.randomUUID(), Owner.WORK);
        var original = (Opened) evidence.open(work, ADDRESS);
        var ref = original.reference();
        assertThat(evidence.open(trace, ref)).isEqualTo(original);
        var finding = new Read(trace.reader(), UUID.randomUUID(), Owner.FINDING);
        var saved = new Read(read(3, "CASE").reader(), UUID.randomUUID(), Owner.CASE);
        assertThat(evidence.open(saved, ref)).isEqualTo(new Unread(Gap.UNAVAILABLE));
        for (var destination : List.of(finding, new Read(saved.reader(), saved.cause(), Owner.CASE, true))) {
            assertThat(evidence.open(destination, ref)).isEqualTo(original);
            assertThat(evidence.references(destination)).containsExactly(ref);
        }
        provider.stored().put("3", new Note("3", "book", "author", "replacement", Instant.EPOCH, "v2", true));
        var identity = Objects.requireNonNull(rows.values().iterator().next().metadata())
                .pin()
                .required("identity")
                .asString();
        when(index.version(1, identity)).thenReturn(Optional.of(ref.object()));
        assertThat(evidence.open(trace, ref.address())).isEqualTo(original);
        evidence.release(1, Owner.WORK, work.cause());
        evidence.release(1, Owner.TRACE, trace.cause());
        doReturn(Gap.UNAVAILABLE).when(provider).open(any(), any());
        var later = new ItemEvidence(
                bindings,
                relations,
                history,
                index,
                fence,
                Clock.fixed(Instant.EPOCH.plusSeconds(31L * 86400), ZoneOffset.UTC),
                objects);
        assertThat(later.open(trace, ADDRESS)).isEqualTo(new Unread(Gap.UNAVAILABLE));
        assertThat(later.open(finding, ref.address())).isEqualTo(original);
        for (var destination : List.of(finding, saved)) {
            assertThat(later.open(destination, ref)).isEqualTo(original);
            later.release(1, destination.owner(), destination.cause());
            verify(index).release(1, destination.owner().name(), destination.cause());
        }
    }

    @Test
    void recoversAnUnpublishedPartOnlyAfterRecheckingAccessAndBytes() {
        var workflow = read(3, "review");
        crash = true;
        assertThatThrownBy(() -> evidence.open(workflow, ADDRESS)).hasMessage("lost reply");
        assertThat(receipts).isEmpty();
        assertThat(rows.values()).extracting(ArtifactIndex.Stored::state).containsExactly("pending");
        crash = false;
        blocked = 3;
        assertThat(evidence.open(workflow, ADDRESS)).isInstanceOf(Unread.class);
        assertThat(receipts).isEmpty();
        blocked = -1;
        assertThat(evidence.open(workflow, ADDRESS)).isInstanceOf(Opened.class);
        verify(objects, times(1)).put(eq(1L), any(), any());
    }

    @Test
    void erasesAnAddressInAnInventoryReceiptOrMemberWithoutChangingUnrelatedWriters() {
        var clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        var scan = new EvidenceText(index, new EvidenceService(null, index, objects, fence, clock, mock()), clock);
        var request = new TextErasure.Request(UUID.randomUUID(), 1, new PersonScope(4L, List.of(), List.of()));
        var matcher = new ErasedText(List.of("chosen"));
        var part = new ItemContent.Part(PartType.TEXT, "first", "v1", ItemContent.Format.TEXT, "No mention")
                .by(new PersonIdentity(1, "other", null), "Robin", Instant.EPOCH);
        var body = new ItemEvidence.Body(
                new ItemContent("3", "v1", List.of(part)),
                Optional.empty(),
                Optional.empty(),
                List.of(),
                List.of(),
                List.of(),
                Optional.empty());
        assertThat(EvidenceText.replace(body, matcher)).isEqualTo(body);
        var address = "docs/@chosen/README";
        var changed = new ArrayList<ArtifactRecords.Copy>();
        for (var kind : List.of("receipt", "inventory", "part")) {
            String text = kind.equals("part")
                    ? EvidenceService.JSON.writeValueAsString(body)
                    : "{\"files\":[{\"path\":\"" + address + "\"}]}";
            var row = new SharedParts(index, objects, clock, kind)
                    .keep(1, kind, text, true, List.of(), List.of(), () -> true);
            changed.add(new ArtifactRecords.Copy(row, kind, kind.equals("part") ? List.of(address) : List.of()));
        }
        when(index.page(eq(1L), eq(new UUID(0, 0)), any(), eq(false))).thenReturn(changed);
        assertThat(scan.replace(request, matcher)).isEqualTo(3);
        for (var copy : changed) verify(index).redact(1, copy.row().id(), null);
    }

    @Test
    void rewritesSomeoneElsesQuoteOnceAndNeverReopensTheOriginal() {
        var reader = read(3, "personal");
        var original = (Opened) evidence.open(reader, ADDRESS);
        var clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        var service = new EvidenceService(null, index, objects, fence, clock, mock());
        var scan = new EvidenceText(index, service, clock);
        var author = new TextErasure.Request(
                UUID.randomUUID(), 1, new PersonScope(null, List.of(new PersonIdentity(1, "author", null)), List.of()));
        var other = new TextErasure.Request(UUID.randomUUID(), 1, new PersonScope(4L, List.of(), List.of()));
        when(index.page(eq(1L), any(), any(), anyBoolean())).thenAnswer(call -> {
            if (!call.getArgument(1).equals(new UUID(0, 0))) return List.of();
            var writers = Set.of(call.<String[]>getArgument(2));
            return rows.entrySet().stream()
                    .filter(entry -> entry.getValue().state().equals("ready"))
                    .filter(entry -> Objects.requireNonNull(entry.getValue().metadata()).dependencies().stream()
                                    .anyMatch(writers::contains)
                            == call.<Boolean>getArgument(3))
                    .map(entry -> new ArtifactRecords.Copy(entry.getValue(), entry.getKey(), List.of()))
                    .toList();
        });
        var words = new ArrayList<String>();
        scan.collect(author, words::add);
        assertThat(words).containsExactly("The @chosen words" + " ".repeat(1100));
        var matcher = new ErasedText(List.of("chosen", "erased"));
        assertThat(scan.replace(author, matcher)).isZero();
        doAnswer(call -> {
                    retain(call.getArgument(2));
                    rows.replaceAll((_, row) -> row.id().equals(call.getArgument(1))
                            ? new ArtifactIndex.Stored(row.id(), null, "deleted", null, null, false)
                            : row);
                    return null;
                })
                .when(index)
                .redact(eq(1L), eq(original.reference().object()), any());
        assertThat(scan.replace(other, matcher)).isOne();
        assertThat(scan.replace(other, matcher)).isZero();
        assertThat(evidence.open(reader, original.reference())).isEqualTo(new Unread(Gap.REFUSED));
        var replacement = rows.values().stream()
                .filter(row -> row.state().equals("ready"))
                .findFirst()
                .orElseThrow();
        var reference = new Reference(original.reference().address(), replacement.id());
        var redacted = (Opened) evidence.open(reader, reference);
        assertThat(redacted.verifies(TEXT, "The [erased] words")).isTrue();
        assertThat(redacted.verifies(TEXT, "chosen")).isFalse();
        verify(objects, times(2)).put(eq(1L), any(), any());
    }

    @Test
    void keepsSmallCiphertextsInTheRowAndLargerOnesInTheBucket() {
        var store = new SharedParts(index, objects, Clock.systemUTC());
        for (int length : List.of(200, 1024, 1025)) {
            var text = "a".repeat(length);
            var part = store.keep(1, "projection", text, true, List.of("source"), List.of(), () -> true);
            assertThat(store.keep(1, "projection", text, true, List.of("source"), List.of(), () -> true)
                            .id())
                    .isEqualTo(part.id());
            assertThatThrownBy(() -> store.open(1, "projection", part.id())).isInstanceOf(SecurityException.class);
            retain(part.id());
            assertThat(store.open(1, "projection", part.id())).isEqualTo(text);
            var pin = Objects.requireNonNull(part.metadata()).pin();
            assertThat(pin.has("ciphertext")).isEqualTo(length <= 1024);
            assertThat(pin.toString()).doesNotContain(text);
        }
        verify(objects, times(1)).put(eq(1L), any(), any());
    }

    private final Set<Long> unavailable = new HashSet<>();

    private Read bound(long connection, String item, String body) {
        return bound(connection, item, body, "PERSONAL", 4);
    }

    private Read bound(long connection, String item, String body, String purpose, long account) {
        var notes =
                new NotebookProvider(Map.of(item, new Note(item, "book", "author", body, Instant.EPOCH, "v1", true)));
        var grants = new ItemReads.Grants() {
            @Override
            public Reader check(Request request) {
                return new Reader(
                        1,
                        connection,
                        account,
                        "https://notes" + connection + ".example",
                        new ConnectionVersion(1, 1),
                        Set.of("author"));
            }

            @Override
            public Optional<Set<String>> liveRestriction(Reader reader, Request request) {
                return unavailable.contains(connection) ? Optional.of(Set.of()) : Optional.empty();
            }
        };
        return new Read(new PartReads<>(notes.integration(), grants, purpose, mock()), UUID.randomUUID(), Owner.TRACE);
    }

    @Test
    void followsStoredMentionsInBothDirectionsWithoutOpeningTheSource() {
        var left = bound(2, "3", "https://notes7.example/9?v1#paragraph");
        var right = bound(7, "9", "referenced");
        var page = new Page(0, 10);
        var destination =
                Address.item("notebook.note", "9").parts(PartType.TEXT).at("v1");
        for (boolean incoming : List.of(false, true)) {
            var source = incoming ? right : left;
            var root = incoming ? destination : ADDRESS;
            // Only the way out names the part of the source that states the relation.
            var target = incoming
                    ? new Located(2, ADDRESS.at("v1").part(TEXT))
                    : new Located(7, destination, List.of(TEXT), Map.of());
            var result = new Matches(List.of(target), Optional.of(Gap.INCOMPLETE), Optional.empty(), Optional.empty());
            when(relations.follow(source.reader(), new Follow(root, "mentions", incoming, page)))
                    .thenReturn(result);
            assertThat(evidence.follow(source, new Follow(root, "links", incoming, page)))
                    .isEqualTo(result);
        }
        assertThat(rows).isEmpty();
    }

    @Test
    void acceptsLinksAcrossConnectionsOnlyWhileBothEndsAreVisible() throws IOException {
        var left = bound(2, "3", "https://notes7.example/9?v1#paragraph");
        var right = bound(7, "9", "The referenced paragraph");
        var readers = List.of(left.reader(), right.reader());
        when(bindings.linked(any())).thenReturn(readers);
        var items = mock(WorkItems.class);
        when(items.items(1, Set.of(3L)))
                .thenReturn(List.of(new WorkItems.Stored(3, "notebook.note", null, 2L, null, null)));
        when(bindings.shared(1, 2, "notebook.note", "3"))
                .thenReturn(new ItemReaders.Destination(left.reader(), ITEM.at("v1")));
        var tools = new WorkTools(evidence, items, bindings, mock(), mock(), mock(), mock(), mock());
        var url = "https://notes7.example/9?v1#paragraph";
        var links = Set.of(url, "https://notes7.example/9?v1#missing", "https://notes7.example.invalid/9", "https://[");
        assertThat(tools.readableLinks(1, 3, 2, links)).containsExactly(url);
        assertThat(tools.readableLinks(1, 3, 7, links)).isEmpty();
        for (long connection : List.of(2L, 7L)) {
            unavailable.add(connection);
            assertThat(tools.readableLinks(1, 3, 2, links)).isEmpty();
            unavailable.remove(connection);
        }
        assertThat(rows).isEmpty();
    }

    @Test
    void allFourOperationsNameOnlyWorkVisibleOnThisConnection() throws IOException {
        var nativeKind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        var name = nativeKind.value();
        var descriptor = mock(ItemDescriptor.class);
        when(descriptor.kind()).thenReturn(nativeKind);
        var descriptors = mock(ItemDescriptorRegistry.class);
        when(descriptors.all()).thenReturn(List.of(descriptor));
        var address = Address.item(name, "3").at("v1");
        var declaration = new Kind(
                "pull_request",
                new Words("pull request", "pull requests"),
                new Help("Read the description.", "Search by number.", List.of("File contents")),
                Map.of(PartType.TEXT, Declared.text("Title and body")),
                Map.of("mentions", "References"));
        doReturn(Map.of(name, declaration)).when(provider).kinds();
        // A find answers with items, and a search with the parts that hold the words.
        doReturn(new Candidates(List.of(address), Optional.empty(), Optional.empty(), Optional.of("v1")))
                .when(provider)
                .query(any(), any(Find.class));
        doReturn(new Candidates(
                        List.of(address.part(TEXT)), Optional.of(Gap.INCOMPLETE), Optional.empty(), Optional.empty()))
                .when(provider)
                .query(any(), any(Search.class));
        var items = mock(WorkItems.class);
        when(items.kinds(1, Set.of(3L))).thenReturn(Map.of(3L, name));
        var labels = mock(RegisteredItemLabels.class);
        var label = new ItemLabel(
                3,
                "#41",
                "Avoid a duplicate delivery",
                "pull request",
                41,
                "project",
                "https://example.org/project/pull/41",
                null);
        var tools = new WorkTools(evidence, items, bindings, descriptors, mock(), mock(), labels, mock());
        var session = read(3, "PERSONAL");
        when(labels.modelLabels(session.reader(), Set.of(new ItemRef(1, 3, nativeKind, 2L))))
                .thenReturn(Map.of(3L, label));
        var find = EvidenceService.JSON.createObjectNode().put("kind", name).put("filter", "");
        var first = tools.invoke(session, List.of(), "find", find).at("/items/0");
        var input = EvidenceService.JSON
                .createObjectNode()
                .put("item", first.required("item").asString())
                .put("partType", "text");
        var search = tools.invoke(session, List.of(), "search", input.deepCopy().put("text", "words"));
        assertThat(search.at("/items/0/partKey").asString()).isEqualTo("text");
        when(relations.follow(eq(session.reader()), any()))
                .thenReturn(new Matches(
                        List.of(new Located(2, address)),
                        Optional.of(Gap.INCOMPLETE),
                        Optional.empty(),
                        Optional.empty()));
        var follow = tools.invoke(session, List.of(), "follow", input.deepCopy().put("relation", "mentions"));
        var opened = tools.invoke(session, List.of(), "open", input);
        for (var item : List.of(first, search.at("/items/0"), follow.at("/items/0"), opened)) {
            assertThat(item.path("title").asString()).isEqualTo(label.title());
            assertThat(item.path("nativeKey").asString()).isEqualTo("#41");
            assertThat(item.path("link").asString()).isEqualTo(label.url());
        }
        assertThat(opened.at("/content/0/partType").asString()).isEqualTo("text");
        assertThat(opened.at("/content/0/partKey").asString()).isEqualTo("text");
        blocked = 3;
        assertThat(tools.invoke(session, List.of(), "find", find).toString()).doesNotContain(label.title(), "#41");
        assertThat(tools.invoke(session, List.of(), "open", input).has("title")).isFalse();
        blocked = 0;
        doReturn(new Candidates(List.of(), Optional.of(Gap.INCOMPLETE), Optional.empty(), Optional.empty()))
                .when(provider)
                .query(any(), any());
        var missing = tools.invoke(session, List.of(), "find", find.deepCopy().put("filter", "removed"));
        assertThat(missing.path("reason").asString()).isEqualTo("incomplete");
        assertThat(missing.at("/notSearched/0").asString()).isEqualTo("File contents");
    }

    @Test
    void theFourOperationsUseTheDeclarationAndRejectUnknownNamesAndBindings() throws IOException {
        var items = mock(WorkItems.class);
        when(items.kinds(1, Set.of(3L))).thenReturn(Map.of(3L, "notebook.note"));
        var tools = new WorkTools(evidence, items, bindings, mock(), mock(), mock(), mock(), mock());
        var input =
                EvidenceService.JSON.createObjectNode().put("kind", "missing").put("filter", "");
        var read = read(3, "PERSONAL");
        var fixed = List.of(ADDRESS.at("v1"));
        assertThat(tools.invoke(read, fixed, "find", input).at("/valid/0").asString())
                .isEqualTo("notebook.note");
        var first = tools.invoke(read, fixed, "find", input.put("kind", "notebook.note"))
                .at("/items/0");
        assertThat(first.path("partTypes").has("text")).isTrue();
        var open = EvidenceService.JSON
                .createObjectNode()
                .put("item", first.required("item").asString())
                .put("partType", "missing");
        assertThat(tools.invoke(read, fixed, "open", open).path("valid").toString())
                .isEqualTo("[\"notebook.book\",\"text\"]");
        open.put("partType", "text");
        assertThat(tools.invoke(read, fixed, "open", open)
                        .at("/content/0/content")
                        .asString())
                .contains("@chosen");
        var wrong = open.deepCopy().put("version", "v2");
        assertThat(tools.invoke(read, fixed, "open", wrong).path("reason").asString())
                .isEqualTo("refused");
        var follow = open.deepCopy().put("relation", "unknown");
        assertThat(tools.invoke(read, fixed, "follow", follow).path("valid").toString())
                .isEqualTo("[\"links\",\"mentions\"]");
        var target = ADDRESS.at("v1");
        when(relations.follow(read.reader(), new Follow(target, "mentions", false, new Page(0, 25))))
                .thenReturn(new Matches(
                        List.of(new Located(
                                2,
                                ITEM.at("v1"),
                                List.of(PartRef.of(PartType.TEXT, "first"), PartRef.of(PartType.TEXT, "second")),
                                Map.of("state", "open"))),
                        Optional.of(Gap.INCOMPLETE),
                        Optional.empty(),
                        Optional.empty()));
        var found = tools.invoke(read, fixed, "follow", follow.put("relation", "mentions"));
        assertThat(found.at("/items/0/from/1/partKey").asString()).isEqualTo("second");
        assertThat(found.at("/items/0/fields/state").asString()).isEqualTo("open");
        assertThat(found.at("/items/0").has("partType")).isFalse();
        var absent = open.deepCopy().put("text", "absent");
        assertThat(tools.invoke(read, fixed, "search", absent)
                        .path("completeAt")
                        .asString())
                .isEqualTo("v1");
        for (String field : List.of("workspace", "connection", "audience", "run", "principal", "versionPolicy")) {
            assertThat(tools.invoke(read, fixed, "open", open.deepCopy().put(field, "fake"))
                            .has("content"))
                    .isFalse();
        }
        blocked = 3;
        assertThat(tools.invoke(read, fixed, "open", open).path("reason").asString())
                .isEqualTo("refused");
    }

    @Test
    void onlyTheSelectedConnectionCanSupplyTheReviewedSource() throws IOException {
        var items = mock(WorkItems.class);
        when(items.kinds(1, Set.of(3L))).thenReturn(Map.of(3L, "notebook.note"));
        when(items.items(1, Set.of(3L)))
                .thenReturn(List.of(new WorkItems.Stored(3, "notebook.note", null, 2L, null, null)));
        var root = read(3, "REVIEW");
        when(bindings.bind(1, 2, 3, ItemReaders.Purpose.REVIEW)).thenReturn(root.reader());
        var access = new PinnedSources.Access(1, 3, "run", UUID.randomUUID().toString(), 1, "PERSONAL");
        var descriptors = mock(ItemDescriptorRegistry.class);
        var source = new SourceKind("note.text");
        when(descriptors.openedSources("notebook.note", "text")).thenReturn(List.of(source));
        var tools = new WorkTools(evidence, items, bindings, descriptors, mock(), mock(), mock(), mock());
        var other = bound(7, "3", "other connection");
        var find = EvidenceService.JSON
                .createObjectNode()
                .put("kind", "notebook.note")
                .put("filter", "");
        var local =
                tools.invoke(root, List.of(), "find", find).at("/items/0/item").asString();
        var linked =
                tools.invoke(other, List.of(), "find", find).at("/items/0/item").asString();
        assertThat(local).startsWith("item:3:").isNotEqualTo(linked);
        when(bindings.linked(root.reader())).thenReturn(List.of(other.reader()));
        var input =
                EvidenceService.JSON.createObjectNode().put("partType", "text").put("version", "v1");
        for (String item : List.of(local, "item:3", "3")) {
            var answer =
                    tools.pinned(access, root.cause(), 3, new ItemVersion("v1", null), "open", input.put("item", item));
            assertThat(answer.source()).isEqualTo(source);
            assertThat(answer.result().required("item").asString()).isEqualTo(item);
        }
        var elsewhere = tools.pinned(
                access,
                root.cause(),
                3,
                new ItemVersion("different-revision", null),
                "open",
                input.put("item", linked));
        assertThat(elsewhere.source()).isEqualTo(new SourceKind("work.part"));
        assertThat(elsewhere.result().at("/content/0/content").asString()).isEqualTo("other connection");
        // A list names the reviewed item as the call did, and the same item on another connection by its reference.
        for (var named : Map.of("3", "3", "item:3", local, linked, linked).entrySet()) {
            var words = EvidenceService.JSON
                    .createObjectNode()
                    .put("item", named.getKey())
                    .put("partType", "text")
                    .put("text", "n");
            assertThat(tools.pinned(access, root.cause(), 3, new ItemVersion("v1", null), "search", words)
                            .result()
                            .at("/items/0/item")
                            .asString())
                    .isEqualTo(named.getValue());
        }
        input.put("item", "item:3:" + "0".repeat(64));
        assertThat(tools.pinned(access, root.cause(), 3, new ItemVersion("v1", null), "open", input)
                        .result()
                        .path("reason")
                        .asString())
                .isEqualTo("refused");
        var follow = input.put("item", local).put("relation", "mentions");
        assertThat(tools.pinned(access, root.cause(), 3, new ItemVersion("v1", null), "follow", follow)
                        .result()
                        .path("reason")
                        .asString())
                .isEqualTo("unsupported");
    }

    @Test
    void pinsOnlyTheAuthenticatedDecimalRootAndReadsEveryCharacterOfALongPart() throws IOException {
        var items = mock(WorkItems.class);
        when(items.kinds(1, Set.of(3L))).thenReturn(Map.of(3L, "notebook.note"));
        when(items.items(1, Set.of(3L)))
                .thenReturn(List.of(new WorkItems.Stored(3, "notebook.note", null, 2L, null, null)));
        var read = read(3, "REVIEW");
        when(bindings.bind(1, 2, 3, ItemReaders.Purpose.REVIEW)).thenReturn(read.reader());
        var access = new PinnedSources.Access(1, 3, "run", UUID.randomUUID().toString(), 1, "PERSONAL");
        var tools = new WorkTools(evidence, items, bindings, mock(), mock(), mock(), mock(), mock());
        var text = "a".repeat(32767) + "🔎" + "tail";
        provider.stored().put("3", new Note("3", "book", "author", text, Instant.EPOCH, "v1", true));
        var input = EvidenceService.JSON.createObjectNode().put("item", "3").put("partType", "text");
        var replay = tools.pinned(access, read.cause(), 3, new ItemVersion("v1", null), "open", input);
        assertThat(replay.fixedVersion()).contains("v1");
        assertThat(replay.writers()).containsExactly(new PersonIdentity(1, "author", null));
        var first = replay.result();
        assertThat(first.toString()).doesNotContain("author", "serverId", "writers");
        assertThat(first.required("item").asString()).isEqualTo("3");
        assertThat(first.required("gap").asString()).isEqualTo("incomplete");
        var next = input.deepCopy().put("cursor", first.required("cursor").asString());
        var last = tools.pinned(access, read.cause(), 3, new ItemVersion("v1", null), "open", next)
                .result();
        assertThat(last.has("gap")).isFalse();
        assertThat(first.at("/content/0/content").asString()
                        + last.at("/content/0/content").asString())
                .isEqualTo(text);
        assertThat(last.required("evidence")).isEqualTo(first.required("evidence"));
        assertThat(tools.pinned(access, read.cause(), 3, new ItemVersion("v1", null), "open", input.put("item", "4"))
                        .result()
                        .has("content"))
                .isFalse();
        assertThat(tools.pinned(
                                access,
                                read.cause(),
                                3,
                                new ItemVersion("v1", null),
                                "open",
                                input.put("item", "item:3"))
                        .result()
                        .required("item")
                        .asString())
                .isEqualTo("item:3");
        blocked = 3;
        assertThat(tools.pinned(access, read.cause(), 3, new ItemVersion("v1", null), "open", next)
                        .result()
                        .has("content"))
                .isFalse();
    }

    @Test
    void anIncompleteAnswerSaysWhatItCanLack() throws IOException {
        var items = mock(WorkItems.class);
        when(items.kinds(1, Set.of(3L))).thenReturn(Map.of(3L, "notebook.note"));
        when(items.items(1, Set.of(3L)))
                .thenReturn(List.of(new WorkItems.Stored(3, "notebook.note", null, 2L, null, null)));
        var read = read(3, "REVIEW");
        when(bindings.bind(1, 2, 3, ItemReaders.Purpose.REVIEW)).thenReturn(read.reader());
        var access = new PinnedSources.Access(1, 3, "run", UUID.randomUUID().toString(), 1, "PERSONAL");
        var tools = new WorkTools(evidence, items, bindings, mock(), mock(), mock(), mock(), mock());
        var part = new ItemContent.Part(PartType.TEXT, "text", "v1", ItemContent.Format.TEXT, "words")
                .by(new PersonIdentity(1, "author", null), null, Instant.EPOCH);
        doReturn(new ItemParts.Content(
                        new ItemContent("3", "v1", List.of(part)),
                        Set.of(),
                        Optional.of(Gap.INCOMPLETE),
                        Optional.of("earlier words")))
                .when(provider)
                .open(any(), any());
        var input = EvidenceService.JSON.createObjectNode().put("item", "3").put("partType", "text");
        var result = tools.pinned(access, read.cause(), 3, new ItemVersion("v1", null), "open", input)
                .result();
        assertThat(result.required("gap").asString()).isEqualTo("incomplete");
        assertThat(result.required("missing").asString()).isEqualTo("earlier words");
    }

    @Test
    void fixesAnIndependentPartOnFirstOpenAndRefusesAChangeOnReplay() throws IOException {
        var items = mock(WorkItems.class);
        when(items.kinds(1, Set.of(3L))).thenReturn(Map.of(3L, "notebook.note"));
        when(items.items(1, Set.of(3L)))
                .thenReturn(List.of(new WorkItems.Stored(3, "notebook.note", null, 2L, null, null)));
        var kind = Objects.requireNonNull(provider.kinds().get("notebook.note"));
        var types = new HashMap<>(kind.parts());
        types.computeIfPresent(NotebookProvider.BOOK, (_, declared) -> declared.own());
        doReturn(Map.of("notebook.note", kind.withParts(types))).when(provider).kinds();
        var read = read(3, "REVIEW");
        when(bindings.bind(1, 2, 3, ItemReaders.Purpose.REVIEW)).thenReturn(read.reader());
        var access = new PinnedSources.Access(1, 3, "run", UUID.randomUUID().toString(), 1, "PERSONAL");
        var tools = new WorkTools(evidence, items, bindings, mock(), mock(), mock(), mock(), mock());
        var input = EvidenceService.JSON.createObjectNode().put("item", "3").put("partType", "notebook.book");
        var answer = tools.pinned(access, read.cause(), 3, new ItemVersion("document-revision", null), "open", input);
        assertThat(answer.fixedVersion()).isEmpty();
        var first = answer.result();
        assertThat(first.required("version").asString()).isEqualTo("v1");
        provider.stored().put("3", new Note("3", "different", "author", "edited", Instant.EPOCH, "v2", true));
        var count = rows.size();
        var current = tools.current(
                access,
                read.cause(),
                3,
                new ItemVersion("document-revision", null),
                "open",
                input.deepCopy().put("version", "v1"));
        assertThat(current.required("version").asString()).isEqualTo("v2");
        assertThat(rows).hasSize(count);
        assertThat(tools.pinned(access, read.cause(), 3, new ItemVersion("document-revision", null), "open", input)
                        .result())
                .isEqualTo(first);
        assertThat(tools.pinned(
                                access,
                                read.cause(),
                                3,
                                new ItemVersion("document-revision", null),
                                "open",
                                input.put("version", "v2"))
                        .result()
                        .required("reason")
                        .asString())
                .isEqualTo("refused");
        doReturn(Optional.empty())
                .when(provider)
                .visibility(any(), eq(ITEM.parts(NotebookProvider.BOOK).at("v1")));
        input.remove("version");
        assertThat(tools.pinned(access, read.cause(), 3, new ItemVersion("document-revision", null), "open", input)
                        .result()
                        .required("reason")
                        .asString())
                .isEqualTo("refused");
    }

    private static final Kind CHANGE = new Kind(
            "pull_request",
            new Words("pull request", "pull requests"),
            new Help("Read the changes.", "Choose a revision."),
            Map.of(PartType.CHANGED_FILE, Declared.text("Files at the verified revision.")),
            Map.of());

    /** The two ends of the change, as Git names them for a changed file. The item names only the head. */
    private static final String ENDS = "v0..v1";

    /** A changed file of note 3 that has the words of the note. */
    private Address file(Address changes, String path) {
        var file = changes.part(PartType.CHANGED_FILE, path);
        var words = Objects.requireNonNull(provider.stored().get("3")).text();
        var part = new ItemContent.Part(PartType.CHANGED_FILE, path, ENDS, ItemContent.Format.CODE, words);
        doReturn(new ItemParts.Content(new ItemContent("3", "v1", List.of(part)), Set.of(), Optional.empty()))
                .when(provider)
                .open(any(), eq(file.at(ENDS)));
        return file;
    }

    @Test
    void capturesEveryChangedMemberAtArrivalAndKeepsTheGapOnAnUnprovedLastPage() {
        doReturn(Map.of("notebook.note", CHANGE)).when(provider).kinds();
        var revision = ITEM.parts(PartType.CHANGED_FILE).at("v1");
        var first = file(revision, "a");
        var second = file(revision, "b");
        var read = read(0, "WORK");
        when(bindings.bind(1, 2, 0, ItemReaders.Purpose.WORK)).thenReturn(read.reader());
        doReturn(Optional.of("published")).when(provider).visibility(any(), any());
        var more = new Page(1, 100);
        doReturn(new Candidates(
                        List.of(first.at(ENDS)), Optional.of(Gap.INCOMPLETE), Optional.of(more), Optional.empty()))
                .when(provider)
                .query(any(), eq(new Search(revision, "", new Page(0, 100))));
        doReturn(new Candidates(
                        List.of(second.at(ENDS)), Optional.of(Gap.INCOMPLETE), Optional.empty(), Optional.empty()))
                .when(provider)
                .query(any(), eq(new Search(revision, "", more)));
        var captured = evidence.captureChanges(1, 2, read.cause(), revision);
        assertThat(captured.opened()).isEqualTo(2);
        assertThat(captured.gap()).contains(Gap.INCOMPLETE);
        assertThat(rows).hasSize(2);
        var retry = evidence.captureChanges(1, 2, read.cause(), revision);
        assertThat(retry).isEqualTo(captured);
        verify(objects, times(2)).put(eq(1L), any(), any());
        assertThatThrownBy(() -> evidence.captureChanges(1, 2, read.cause(), ADDRESS))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aVerifiedRevisionStoresItsChangedFilesBeforeTheEventReturns() {
        var items = mock(WorkItems.class);
        when(items.kinds(1, Set.of(3L))).thenReturn(Map.of(3L, "notebook.note"));
        doReturn(Map.of("notebook.note", CHANGE)).when(provider).kinds();
        var revision = ITEM.parts(PartType.CHANGED_FILE).at("v1");
        var file = file(revision, "file");
        doReturn(Optional.of("published")).when(provider).visibility(any(), any());
        doReturn(new Candidates(List.of(file.at(ENDS)), Optional.empty(), Optional.empty(), revision.version()))
                .when(provider)
                .query(any(), eq(new Search(revision, "", new Page(0, 100))));
        var reader = read(0, "WORK").reader();
        when(bindings.bind(1, 2, 0, ItemReaders.Purpose.WORK)).thenReturn(reader);
        var source = new Observation.Cause(new Receiver(1, 2), Optional.empty(), "inbox:3:0", Instant.EPOCH);
        var event = new Observation(
                EventType.NEW_VERSION,
                "3",
                "open",
                revision.version().map(ProviderVersion::new),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Observation.Actor.PERSON,
                Optional.empty(),
                Optional.of(Instant.EPOCH),
                Observation.Address.SHARED);
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(ChangedFiles.class, () -> new ChangedFiles(items, evidence));
            context.refresh();
            context.publishEvent(new Observation.Observed(source, Optional.empty(), event));
            assertThat(rows).isEmpty();
            var delivery = new Observation.Observed(source, Optional.of(new DeliveryId("3")), event);
            when(index.version(eq(1L), anyString()))
                    .thenAnswer(call -> rows.values().stream()
                            .filter(row -> Objects.requireNonNull(row.metadata())
                                    .pin()
                                    .path("identity")
                                    .asString()
                                    .equals(call.getArgument(1)))
                            .map(ArtifactIndex.Stored::id)
                            .findFirst());
            context.publishEvent(delivery);
            assertThat(rows).hasSize(2);
            assertThat(receipts).hasSize(2);
            context.publishEvent(delivery);
            assertThat(receipts).hasSize(2);
            var review = read(3, "REVIEW");
            var list = new Search(revision, "", new Page(0, 25));
            assertThat(evidence.search(review, list).items()).containsExactly(file);
            assertThat(evidence.search(review, new Search(revision, "CHOSEN", list.page()))
                            .items())
                    .containsExactly(file);
            var unversioned = ITEM.parts(PartType.CHANGED_FILE);
            doReturn(new Candidates(List.of(file.at(ENDS)), Optional.empty(), Optional.empty(), revision.version()))
                    .when(provider)
                    .query(any(), eq(new Search(unversioned, "", new Page(0, 1))));
            assertThat(evidence.search(review, new Search(unversioned, "CHOSEN", list.page()))
                            .items())
                    .containsExactly(file);
            var saved = new Read(read(3, "CASE").reader(), UUID.randomUUID(), Owner.CASE);
            var held = new Read(saved.reader(), saved.cause(), Owner.CASE, true);
            assertThat(evidence.search(saved, list).gap()).contains(Gap.UNAVAILABLE);
            assertThat(evidence.search(held, list).items()).containsExactly(file);
            assertThat(evidence.references(saved))
                    .extracting(Reference::address)
                    .containsExactly(file);
            when(index.version(eq(1L), anyString())).thenThrow(new AssertionError("Live inventory lookup"));
            var replay = evidence.search(saved, list);
            assertThat(replay.items()).containsExactly(file);
            assertThat(replay.completeAt()).contains("v1");
            assertThat(evidence.search(saved, new Search(revision, "CHOSEN", list.page()))
                            .items())
                    .containsExactly(file);
            verify(provider, times(1)).query(any(), eq(new Search(revision, "", new Page(0, 100))));
            blocked = 3;
            assertThat(evidence.search(saved, list).gap()).contains(Gap.REFUSED);
            assertThat(evidence.search(review, list).gap()).contains(Gap.REFUSED);
            verify(objects, times(1)).put(eq(1L), any(), any());
        }
    }

    @Test
    void aPersonalSessionStartsWithDiscoveryAndASharedSessionUsesTheSelectedDestination() throws IOException {
        var items = mock(WorkItems.class);
        var selected = new WorkItems.Stored(3, "notebook.note", null, 2L, null, null);
        when(items.kinds(1, Set.of(3L))).thenReturn(Map.of(3L, "notebook.note"));
        when(items.items(1, Set.of(3L))).thenReturn(List.of(selected));
        var personal = read(3, "PERSONAL");
        var shared = read(0, "SHARED");
        when(bindings.personal(1, 3)).thenReturn(personal.reader());
        var root = ((PartReads<?>) shared.reader()).destination("notebook.note", "3");
        assertThat(root).isEqualTo(ITEM.at("v1"));
        when(bindings.shared(1, 2, "notebook.note", "3"))
                .thenReturn(new ItemReaders.Destination(shared.reader(), root));
        var tools = new WorkTools(evidence, items, bindings, mock(), mock(), mock(), mock(), mock());
        var find = EvidenceService.JSON
                .createObjectNode()
                .put("kind", "notebook.note")
                .put("filter", "");
        var token = tools.personal(1, 3, personal.cause(), "find", find)
                .at("/items/0/item")
                .asString();
        var input = EvidenceService.JSON.createObjectNode().put("item", token).put("partType", "text");
        var opened = tools.personal(1, 3, personal.cause(), "open", input);
        assertThat(opened.required("state").asString()).isEqualTo("opened");
        assertThat(tools.personal(
                                1, 3, personal.cause(), "open", input.deepCopy().put("version", "v2"))
                        .required("reason")
                        .asString())
                .isEqualTo("refused");
        when(bindings.personal(1, 4)).thenThrow(new SecurityException());
        assertThat(tools.personal(1, 4, personal.cause(), "open", input).has("content"))
                .isFalse();
        var ask = input.deepCopy().put("item", "3");
        assertThat(tools.shared(1, 3, shared.cause(), "open", ask).required("evidence"))
                .isEqualTo(opened.required("evidence"));
        assertThat(receipts).hasSize(2);
        assertThat(rows).hasSize(1);
        assertThat(tools.personal(1, 0, personal.cause(), "find", find)
                        .required("reason")
                        .asString())
                .isEqualTo("refused");
        blocked = 3;
        assertThat(tools.personal(1, 3, personal.cause(), "open", input).has("content"))
                .isFalse();
        when(items.items(1, Set.of(3L))).thenReturn(List.of(selected)).thenReturn(List.of());
        assertThat(tools.shared(1, 3, shared.cause(), "open", ask).has("content"))
                .isFalse();
        doReturn(true).when(provider).restricted(any(), eq(root));
        assertThatThrownBy(() -> ((PartReads<?>) shared.reader()).destination("notebook.note", "3"))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void allAudiencesDiscoverSearchAndReadAnAdditionalPartWithoutANewTool() throws IOException {
        var items = mock(WorkItems.class);
        when(items.kinds(1, Set.of(3L))).thenReturn(Map.of(3L, "notebook.note"));
        var tools = new WorkTools(evidence, items, bindings, mock(), mock(), mock(), mock(), mock());
        var find = EvidenceService.JSON
                .createObjectNode()
                .put("kind", "notebook.note")
                .put("filter", "");
        for (var reader : List.of(read(0, "REVIEW"), read(0, "SHARED"), read(3, "PERSONAL"))) {
            var first = tools.invoke(reader, List.of(), "find", find).at("/items/0");
            assertThat(first.required("partTypes").has("notebook.book")).isTrue();
            var ask = EvidenceService.JSON
                    .createObjectNode()
                    .put("item", first.required("item").asString())
                    .put("partType", "notebook.book")
                    .put("version", "v1");
            var result =
                    tools.invoke(reader, List.of(), "search", ask.deepCopy().put("text", "book"));
            assertThat(result.at("/items/0/partType").asString()).isEqualTo("notebook.book");
            assertThat(result.at("/items/0/partKey").asString()).isEqualTo("name");
            var opened = tools.invoke(reader, List.of(), "open", ask);
            assertThat(opened.at("/content/0/content").asString()).isEqualTo("book");
            assertThat(opened.toString()).doesNotContain("@chosen");
        }
        assertThat(rows).hasSize(1);
        assertThat(receipts).hasSize(3);
    }
}

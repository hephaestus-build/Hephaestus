package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Reader;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.About;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.PartRef;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Shared;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ReadingContract;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents.Payload;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineReaders;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineActions;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Comment;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Entry;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Occurrence;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Stored;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionOperations;

@Tag("unit")
class OutlinePartsTest {
    private static final String KIND = DocumentEvents.DOCUMENT.value();
    private static final String COMMENT = "718e3aa2-839f-4857-b55b-b90cbad212ea";
    private static final String FILE = "74a939c9-bc1a-442f-9756-af5dfed11145";
    private static final String ORIGIN = "https://outline.example.org";
    private static final Instant NOW = Instant.parse("2026-12-29T05:00:00Z");
    private static final String SECOND = "0d9c7c1e-4f0b-4a37-9c6c-2f3b1a5e8d10";
    private static final Address DOCUMENT = Address.item(KIND, "41");
    private static final Address TEXT = DOCUMENT.parts(PartType.TEXT);
    private static final Address COMMENTS = DOCUMENT.parts(PartType.COMMENT);
    private static final Address ATTACHMENTS = DOCUMENT.parts(PartType.ATTACHMENT);
    private final Outline sources = mock();
    private final OutlineReaders viewers = mock();
    private final OutlineWorkRepository documents = mock();
    private final ItemReads.Grants grants = mock();
    private final Outline.Server server =
            new Outline.Server(new Connection(7, 21, "outline", "team"), true, ORIGIN, ORIGIN, null, 11L);
    private final OutlineReaders.Reader viewer =
            new OutlineReaders.Reader(List.of("reader"), List.of(1L), NOW.minusSeconds(60), NOW, 3, 4);
    private final Occurrence first =
            new Occurrence(41, 19, 1, 77, 2, NOW, "writer", null, NOW, "PUBLISHED", null, null, "");
    private final ObjectProvider<ConnectionClients> clients = mock();
    private final ApplicationEventPublisher events = mock();
    private Authorized reads;
    private Integration<Void, Void, Payload, OutlineParts.Scope> integration;

    @BeforeEach
    void bind() {
        var permissions = mock(OutlineDocumentPermission.class);
        when(permissions.identities(7, 19)).thenReturn(List.of(PersonIdentity.of(11, "writer", "team")));
        when(sources.active(7)).thenReturn(List.of(server));
        when(viewers.viewer(7, 42, server)).thenReturn(Optional.of(viewer));
        when(grants.check(any()))
                .thenReturn(new Reader(7, 21, 42, ORIGIN, new ConnectionVersion(3, 4), Set.of("reader")));
        when(documents.entries(eq(7L), eq(server), eq(viewer), anyLong(), any(), nullable(String.class)))
                .thenReturn(List.of(new Entry(41, 19, 2, "A road map", "plan", null)));
        when(documents.occurrences(eq(7L), eq(server), eq(viewer), eq(41L), any(), any()))
                .thenReturn(List.of(first));
        when(documents.content(7, server, viewer, 41, first))
                .thenReturn(Optional.of(new OutlineWorkRepository.Content(
                        19, "[Plan](/doc/plan)\n![Diagram](/api/attachments.redirect?id=" + FILE + ")", null, null)));
        var parts = new OutlineParts(
                new OutlineAccess(sources, viewers, documents),
                documents,
                viewers,
                permissions,
                clients,
                TransactionOperations.withoutTransaction(),
                events);
        var connect = mock(Integration.Connect.class);
        when(connect.provider()).thenReturn("outline");
        integration = new Integration<>(
                connect,
                new OutlineRead(mock(), parts, mock()),
                mock(),
                OutlineParts.Scope::new,
                new OutlineWebhookEvents(),
                new OutlineActions(mock()).declarations());
        reads = new PartReads<>(integration, grants, "VIEW", mock());
    }

    @ParameterizedTest
    @ValueSource(strings = {"SHARED", "REVIEW"})
    void systemReadsOnlyItsSelectedDocumentRevisionAndCannotSeeItsCollection(String purpose) {
        var selected = new OutlineReaders.Reader(List.of(), List.of(), NOW.minusSeconds(60), NOW, 3, 4, 41);
        when(grants.check(any())).thenReturn(new Reader(7, 21, 0, ORIGIN, new ConnectionVersion(3, 4), Set.of()));
        when(viewers.shared(7, server, 41)).thenReturn(Optional.of(selected));
        when(viewers.permittedSubjects(eq(server), any())).thenReturn(Set.of("writer"));
        when(documents.entries(eq(7L), eq(server), eq(selected), eq(41L), any(), isNull()))
                .thenReturn(List.of(new Entry(41, 19, 2, "A road map", "plan", "Private plans")));
        when(documents.occurrences(eq(7L), eq(server), eq(selected), eq(41L), any(), any()))
                .thenReturn(List.of(first));
        when(documents.content(7, server, selected, 41, first))
                .thenReturn(Optional.of(new OutlineWorkRepository.Content(19, "Review", null, null)));
        when(documents.comments(7, server, selected, 41, first))
                .thenReturn(List.of(new Comment(COMMENT, null, "writer", null, NOW, NOW, "Why?", null, null, null)));
        var origin = new PartReads<>(integration, grants, purpose, mock());
        var destination =
                "REVIEW".equals(purpose) ? origin.reviewDestination(KIND, "41", "2") : origin.destination(KIND, "41");
        assertThat(destination).isEqualTo(DOCUMENT.at("2"));
        Shared audience = (connection, target, projection, workspace, members) ->
                destination.item().equals(target.item())
                        && origin.visibleToItemReaders(destination, target, projection);
        var shared = new PartReads<>(integration, grants, purpose, mock(), Optional.of(audience));
        assertThat(shared.open(destination))
                .isInstanceOfSatisfying(
                        Content.class,
                        document -> assertThat(document.value().fields())
                                .containsEntry("title", "A road map")
                                .doesNotContainKey("collection"));
        assertThat(shared.describe(destination).orElseThrow().parts()).containsKeys(PartType.COMMENT, PartType.TEXT);
        var discussion = (Content) shared.open(COMMENTS);
        assertThat(discussion.value().parts())
                .singleElement()
                .extracting(ItemContent.Part::content)
                .isEqualTo("Why?");
        assertThat(shared.open(destination.field("collection"))).isEqualTo(Gap.UNRESOLVED);
        assertThat(shared.open(COMMENTS.at("1"))).isEqualTo(Gap.REFUSED);
        var captured = COMMENTS.at(discussion.value().version());
        assertThat(shared.open(captured)).isEqualTo(discussion);
        when(documents.comments(7, server, selected, 41, first)).thenReturn(List.of());
        assertThat(shared.open(captured)).isEqualTo(Gap.REFUSED);
        assertThat(shared.open(TEXT)).isEqualTo(Gap.REFUSED);
        assertThat(shared.open(Address.item(KIND, "42").at("2").parts(PartType.TEXT)))
                .isEqualTo(Gap.REFUSED);
        when(viewers.shared(7, server, 41)).thenReturn(Optional.empty());
        assertThat(shared.open(destination)).isEqualTo(Gap.REFUSED);
    }

    @Test
    void readsADocumentAsTheContractOfEachReaderSays() {
        when(viewers.permittedSubjects(eq(server), any())).thenReturn(Set.of("writer"));
        when(documents.comments(7, server, viewer, 41, first))
                .thenReturn(List.of(new Comment(COMMENT, null, "writer", null, NOW, NOW, "Why?", null, null, null)));
        var read = ReadingContract.item(reads, DOCUMENT.at("2"));
        assertThat(read.get(PartType.TEXT))
                .singleElement()
                .satisfies(text -> assertThat(text.says("[Plan]")).isTrue());
        assertThat(read.get(PartType.COMMENT))
                .singleElement()
                .extracting(ItemContent.Part::content)
                .isEqualTo("Why?");
    }

    @Test
    void onlyAFixedRevisionCanCompleteAPagedSearch() {
        when(documents.content(7, server, viewer, 41, first))
                .thenReturn(Optional.of(new OutlineWorkRepository.Content(
                        19,
                        "![One](/api/attachments.redirect?id=" + FILE + ")\n![Two](/api/attachments.redirect?id="
                                + SECOND + ")",
                        null,
                        null)));
        var firstPage = reads.search(new Search(ATTACHMENTS, "", new Page(0, 1)));
        assertThat(firstPage.completeAt()).isEmpty();
        var last = firstPage.next().orElseThrow();
        assertThat(reads.search(new Search(ATTACHMENTS, "", last)).completeAt()).isEmpty();
        var result = reads.search(new Search(ATTACHMENTS.at("2"), "", last));
        assertThat(result.completeAt()).contains("2");
        assertThat(result.items()).containsExactly(DOCUMENT.at("2").part(PartType.ATTACHMENT, SECOND));
        assertThat(result.next()).isEmpty();
    }

    @Test
    void documentAndItsLinksUseTheSameCurrentGrant() {
        when(documents.search(eq(7L), eq(server), eq(viewer), any(), any(), eq("Diagram"), eq(0), eq(6)))
                .thenReturn(List.of(new OutlineWorkRepository.Hit(41, 2)));
        var found = reads.find(new Find(KIND, "Diagram", new Page(0, 5)));
        assertThat(found.items()).containsExactly(DOCUMENT.at("2"));
        var result = reads.search(new Search(TEXT, "Diagram", new Page(0, 5)));
        assertThat(result.completeAt()).contains("2");
        assertThat(result.items()).singleElement().satisfies(hit -> {
            assertThat(hit.whole()).isEqualTo(DOCUMENT.at("2").part(PartType.TEXT, "text"));
            assertThat(hit.location()).isPresent();
        });
        var url = URI.create(ORIGIN + "/doc/plan");
        var target = reads.resolve(url).orElseThrow();
        assertThat(target).isEqualTo(DOCUMENT.at("2"));
        assertThat(reads.link(target)).contains(url);
        assertThat(reads.open(TEXT.at("1"))).isEqualTo(Gap.REFUSED);
        assertThat(reads.open(DOCUMENT.field("collection"))).isEqualTo(Gap.UNRESOLVED);
        when(viewers.viewer(7, 42, server)).thenReturn(Optional.empty());
        assertThat(reads.open(TEXT)).isEqualTo(Gap.REFUSED);
        assertThat(reads.resolve(url)).isEmpty();
        assertThat(reads.find(new Find(KIND, "", new Page(0, 5))).items()).isEmpty();
    }

    @Test
    void pagesThePermittedDocumentsBeforeOpeningTheirBodies() {
        when(documents.browse(eq(7L), eq(server), eq(viewer), any(), any(), eq(2), eq(2)))
                .thenReturn(List.of(new OutlineWorkRepository.Hit(41, 2), new OutlineWorkRepository.Hit(43, 5)));
        var matches = reads.find(new Find(KIND, "", new Page(2, 1)));
        assertThat(matches.items()).containsExactly(DOCUMENT.at("2"));
        assertThat(matches.next()).contains(new Page(3, 1));
    }

    @Test
    void aRestrictedImportCannotBeFoundOrOpened() {
        when(grants.liveRestriction(any(), any())).thenReturn(Optional.of(Set.of("42")));
        assertThat(reads.open(TEXT)).isEqualTo(Gap.REFUSED);
        assertThat(reads.open(DOCUMENT)).isEqualTo(Gap.REFUSED);
        assertThat(reads.find(new Find(KIND, "", new Page(0, 5))).items()).isEmpty();
    }

    @Test
    void changingOrRemovingACommentInvalidatesItsAddressWithoutChangingTheDocumentRevision() {
        var row = new Comment(COMMENT, null, "reader", "Anita", NOW, NOW, "Why?", "Plan", null, null);
        when(viewers.permittedSubjects(eq(server), any())).thenReturn(Set.of("reader", "writer"));
        when(documents.comments(7, server, viewer, 41, first)).thenReturn(List.of(row));
        var url = URI.create(ORIGIN + "/doc/plan?commentId=" + COMMENT);
        var target = reads.resolve(url).orElseThrow();
        assertThat(target.part()).contains(PartRef.of(PartType.COMMENT, COMMENT));
        var result = (Content) reads.open(target);
        assertThat(result.value().parts()).singleElement().satisfies(p -> {
            assertThat(p.ref()).isEqualTo(PartRef.of(PartType.COMMENT, COMMENT));
            assertThat(p.version()).isEqualTo(target.version().orElseThrow());
            assertThat(p.content()).isEqualTo("Why?");
            assertThat(p.about())
                    .isEqualTo(new About(
                            PartRef.of(PartType.TEXT, "text"), Optional.of(Location.text("Plan")), Optional.of("2")));
            var writer = Objects.requireNonNull(p.by());
            assertThat(writer.writer()).isEqualTo(PersonIdentity.of(11, "reader", "team"));
            assertThat(writer.name()).isEqualTo("Anita");
            assertThat(writer.time()).isEqualTo(NOW);
        });
        assertThat(result.gap()).isEmpty();
        assertThat(result.writers())
                .containsExactlyInAnyOrder(
                        PersonIdentity.of(11, "writer", "team"), PersonIdentity.of(11, "reader", "team"));
        assertThat(reads.link(target)).contains(url);
        var page = new Page(0, 5);
        assertThat(reads.search(new Search(COMMENTS, "reader", page)).items()).isEmpty();
        assertThat(reads.search(new Search(COMMENTS, "Why?", page)).items())
                .extracting(Address::partKey)
                .containsExactly(Optional.of(COMMENT));
        when(documents.comments(7, server, viewer, 41, first))
                .thenReturn(List.of(
                        new Comment(COMMENT, null, "reader", "Anita", NOW, NOW, "Changed", "Plan", null, null)));
        assertThat(reads.open(target)).isEqualTo(Gap.REFUSED);
        when(documents.comments(7, server, viewer, 41, first)).thenReturn(List.of());
        assertThat(reads.resolve(url)).isEmpty();
        assertThat(reads.open(TEXT.at("2"))).isInstanceOf(Content.class);
    }

    /** A Check can rest on "nobody commented" only when Outline returned the whole list and none of it is hidden. */
    @Test
    void aListIsCompleteOnlyWhenAllOfItWasReadAndIsShown() {
        when(viewers.permittedSubjects(eq(server), any())).thenReturn(Set.of("reader", "writer"));
        var saved = new Occurrence(41, 19, 1, 77, 2, NOW, "writer", null, NOW, "REVISED", "writer", null, "r1");
        when(documents.occurrences(eq(7L), eq(server), eq(viewer), eq(41L), any(), any()))
                .thenReturn(List.of(first, saved));
        assertThat(comments()).as("never read").contains(Gap.INCOMPLETE);
        assertThat(versions().gap()).as("never read").contains(Gap.INCOMPLETE);

        when(documents.stored(7, 21, first)).thenReturn(Optional.of(new Stored(0L, 1L)));
        assertThat(comments()).as("no comments").isEmpty();
        assertThat(versions().gap()).as("one revision").isEmpty();
        assertThat(versions().value().versions().orElseThrow())
                .extracting(ItemContent.Version::id)
                .containsExactly("r1");
        assertThat(((Content) reads.open(DOCUMENT)).value().versions())
                .as("an item that was not asked for its versions does not say that it has none")
                .isEmpty();

        when(documents.stored(7, 21, first)).thenReturn(Optional.of(new Stored(1L, 2L)));
        assertThat(comments()).as("a hidden comment").contains(Gap.INCOMPLETE);
        assertThat(versions().gap()).as("a hidden revision").contains(Gap.INCOMPLETE);
    }

    private Optional<Gap> comments() {
        return ((Content) reads.open(COMMENTS)).gap();
    }

    @Test
    void onlyAnOpenedDocumentWithoutWholeListsIsReadBeforeTheOthers() {
        assertThat(reads.describe(TEXT.at("2"))).isPresent();
        assertThat(reads.covers(COMMENTS)).isTrue();
        when(documents.stored(7, 21, first)).thenReturn(Optional.of(new Stored(0L, 0L)));
        assertThat(reads.open(TEXT.at("2"))).isInstanceOf(Content.class);
        verifyNoInteractions(events);

        when(documents.stored(7, 21, first)).thenReturn(Optional.of(new Stored(0L, null)));
        assertThat(reads.open(TEXT.at("2"))).isInstanceOf(Content.class);
        verify(events).publishEvent(new OutlineDocumentOpened(7, 21, 19));
    }

    private Content versions() {
        return (Content) reads.versions(DOCUMENT);
    }

    @Test
    void theTalkOfADocumentSaysWhichThreadsAreResolved() {
        var system = new OutlineReaders.Reader(List.of(), List.of(), NOW.minusSeconds(60), NOW, 3, 4, 41);
        when(grants.check(any())).thenReturn(new Reader(7, 21, 0, ORIGIN, new ConnectionVersion(3, 4), Set.of()));
        when(viewers.shared(7, server, 41)).thenReturn(Optional.of(system));
        when(viewers.permittedSubjects(eq(server), any())).thenReturn(Set.of("reader", "writer"));
        when(documents.entries(eq(7L), eq(server), eq(system), eq(41L), any(), isNull()))
                .thenReturn(List.of(new Entry(41, 19, 2, "A road map", "plan", null)));
        when(documents.occurrences(eq(7L), eq(server), eq(system), eq(41L), any(), any()))
                .thenReturn(List.of(first));
        when(documents.content(7, server, system, 41, first))
                .thenReturn(Optional.of(new OutlineWorkRepository.Content(19, "Plan", null, null)));
        when(documents.comments(7, server, system, 41, first))
                .thenReturn(List.of(
                        new Comment(COMMENT, null, "reader", "Anita", NOW, NOW, "Why?", "Plan", null, null),
                        new Comment("child", COMMENT, "reader", "Anita", NOW, NOW, "Because.", null, null, null),
                        new Comment("done", null, "reader", "Anita", NOW, NOW, "Old", "Plan", NOW, "reader"),
                        new Comment("late", "done", "reader", "Anita", NOW, NOW, "Old reply", null, null, null)));
        assertThat(reads.messages(DOCUMENT.at("2")))
                .as("a person does not read for everybody")
                .isEmpty();
        var shared = new PartReads<>(integration, grants, "SHARED", mock(), Optional.of((_, _, _, _, _) -> true));
        assertThat(shared.messages(DOCUMENT.at("2")).orElseThrow().messages())
                .extracting(
                        ItemParts.Posted::thread,
                        ItemParts.Posted::id,
                        ItemParts.Posted::top,
                        ItemParts.Posted::text,
                        ItemParts.Posted::resolved)
                .containsExactly(
                        tuple(COMMENT, COMMENT, false, "Why?", false),
                        tuple(COMMENT, "child", false, "Because.", false),
                        tuple("done", "done", false, "Old", true),
                        tuple("done", "late", false, "Old reply", true));
    }

    @Test
    void aReplyCannotRevealAThreadWhoseAuthorWithheldPermission() {
        when(viewers.permittedSubjects(eq(server), any())).thenReturn(Set.of("reader"));
        when(documents.comments(7, server, viewer, 41, first))
                .thenReturn(List.of(
                        new Comment(COMMENT, null, "other", null, NOW, NOW, "Why?", "Plan", null, null),
                        new Comment("child", COMMENT, "reader", null, NOW, NOW, "Reply", null, null, null)));
        assertThat(((Content) reads.open(COMMENTS)).value().parts()).isEmpty();
    }

    @Test
    void anImageHasACaptionAndRemainsBoundToItsDocumentAndRevision() {
        var address = DOCUMENT.at("2").part(PartType.ATTACHMENT, FILE);
        var result = (Content) reads.open(address);
        assertThat(result.value().parts())
                .containsExactly(
                        new ItemContent.Part(PartType.ATTACHMENT, FILE, "2", ItemContent.Format.IMAGE, "Diagram"));
        assertThat(result.gap()).isEmpty();
        assertThat(reads.open(address.at("1"))).isEqualTo(Gap.REFUSED);
        when(viewers.viewer(7, 42, server)).thenReturn(Optional.empty());
        assertThat(reads.open(address)).isEqualTo(Gap.REFUSED);
    }

    @Test
    void theImageReadRequiresTheSameDocumentGrantAfterTheDownload() {
        var address = DOCUMENT.at("2").part(PartType.ATTACHMENT, FILE);
        var opened = (Content) reads.open(address);
        assertThat(reads.image(address.at("1"), opened)).isEqualTo(Gap.UNAVAILABLE);
        assertThat(reads.image(DOCUMENT.at("2").part(PartType.ATTACHMENT, COMMENT), opened))
                .isEqualTo(Gap.REFUSED);
        verifyNoInteractions(clients);
        var connections = mock(ConnectionClients.class);
        var client = mock(ConnectionClient.class);
        when(clients.getObject()).thenReturn(connections);
        when(connections.open(new Receiver(7, 21))).thenReturn(client);
        var request = new OutlineRequests.Attachment(UUID.fromString(FILE), new ConnectionVersion(3, 4));
        var image = new ItemParts.Image(new byte[] {1, 2});
        when(client.send(OutlineRequests.IMAGE, request)).thenReturn(image).thenAnswer(call -> {
            when(viewers.viewer(7, 42, server)).thenReturn(Optional.empty());
            return image;
        });
        assertThat(reads.image(address, opened)).isSameAs(image);
        assertThat(reads.image(address, opened)).isEqualTo(Gap.REFUSED);
    }

    @Test
    void onlyNativeFileReferencesAreExposed() {
        var references = OutlineLinks.references(
                URI.create(ORIGIN),
                "2",
                "[off site](https://other.example.org/api/attachments.redirect?id=" + FILE + ")\n"
                        + "[signed](/api/attachments.redirect?id=" + FILE + "&signature=other)\n"
                        + "[redirect](/doc/plan?redirect=other)\n"
                        + "![image](/api/attachments.redirect?id=" + FILE + ")");
        assertThat(references.attachments())
                .containsExactly(
                        new ItemContent.Part(PartType.ATTACHMENT, FILE, "2", ItemContent.Format.IMAGE, "image"));
        assertThat(references.links()).isEmpty();
    }
}

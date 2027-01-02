package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures.messageUse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.slack.api.model.File;
import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageUse;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ReadingContract;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadProjection;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ThreadDiscussion;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackCalls;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageDetails;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackAccess;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackAccess.Selection;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadMessages;
import de.tum.cit.aet.hephaestus.context.queries.ItemText;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import tools.jackson.databind.ObjectMapper;

class SlackPartsTest extends BaseUnitTest {
    @Mock
    private ItemAccess<SlackAccess.Scope> access;

    @Test
    void shouldKeepNamesAndMentionsOutOfTheFileCaption() {
        var requests = mock(MessageRequests.class);
        var grant = mock(MessageGrant.class);
        when(requests.findWithBot(7, 21, "T1", ConnectionPurpose.WORK)).thenReturn(Optional.of(grant));
        String ts = "1700000000.000000";
        var sent = Instant.ofEpochSecond(1700000000);
        var turn = new ThreadDiscussion.Message(ts, sent, false, false, "UHIDDEN", "Ask <@USECOND>", null, "Ari", null);
        var view = new SlackParts.View(
                new MessageTeam(7, "T1", "UBOT", new ConnectionFencingToken(21, IntegrationKind.SLACK, 1, 1), null),
                new SlackAccess.Selection(5, 9, "T1", "C1", ts, ts, true, true),
                new ThreadDiscussion.Discussion(ts, List.of(turn), false),
                "v1");
        var message = new Message();
        message.setTs(ts);
        message.setUser(turn.author());
        message.setText(turn.text());
        var file = new File();
        file.setId("F1");
        file.setUser(turn.author());
        file.setUserTeam("T1");
        file.setChannels(List.of("C1"));
        file.setFileAccess("visible");
        file.setMode("hosted");
        file.setName("diagram for <@USECOND|alias>.png");
        file.setFiletype("png");
        file.setSize(195);
        message.setFiles(List.of(file));
        var slack = mock(SlackMessageService.class);
        when(slack.currentPage(grant, "C1", ts, ts, ts))
                .thenReturn(Optional.of(new SlackMessageService.HistoryPage(
                        List.of(message), null, new SlackMessageDetails.Scopes(false, true))));
        var files = new SlackFiles(requests, slack, mock(SlackCalls.class));
        var address = ItemParts.Address.item("slack.thread", "5").parts(PartType.ATTACHMENT);
        var opened = (ItemParts.Content) files.open(view, address);
        var writer = new PersonIdentity(9, "UHIDDEN", "T1");
        assertThat(opened.writers()).containsExactly(writer);
        var part = opened.value().parts().getFirst();
        assertThat(part.content()).isEqualTo("diagram for @someone.png");
        assertThat(part.ref()).isEqualTo(ItemContent.PartRef.of(PartType.ATTACHMENT, ts + "/F1"));
        assertThat(part.by()).isEqualTo(new ItemContent.Written(writer, "Ari", sent));
        assertThat(part.parent()).isEqualTo(ItemContent.PartRef.of(PartType.COMMENT, ts));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SHARED", "PERSONAL"})
    void shouldKeepTheWriterOfThePartWhenSlackHasNoDisplayName(String purpose) {
        var reader = new AccessRule.Reader(
                7,
                21,
                purpose.equals("SHARED") ? 0 : 11,
                "https://slack.com",
                new ConnectionVersion(1, 1),
                purpose.equals("SHARED") ? Set.of() : Set.of("UREADER"));
        when(access.parameters())
                .thenReturn(new SlackAccess.Scope(
                        reader, new AccessRule.Request(purpose, Set.of(PartType.COMMENT.wire()))));
        var selections = mock(SlackAccess.class);
        String ts = "1700000000.000000";
        var selection = new SlackAccess.Selection(5, 9, "T1", "C1", ts, ts, true, true);
        when(selections.list(access, 5, 0, 1)).thenReturn(List.of(selection));
        var teams = mock(MessageTeams.class);
        var team = new MessageTeam(7, "T1", "UBOT", new ConnectionFencingToken(21, IntegrationKind.SLACK, 1, 1), null);
        when(teams.findUse(7, 21)).thenReturn(new MessageUse(team, false));
        var projection = mock(ThreadProjection.class);
        when(projection.threadReadability(7, "T1", "C1", ts)).thenReturn(ThreadProjection.ThreadReadability.READABLE);
        var json = new ObjectMapper();
        var payload = json.createObjectNode();
        payload.putArray("messages")
                .addObject()
                .put("ts", ts)
                .put("author", "UHIDDEN")
                .put("text", "Ask <@USECOND> about the deadline.");
        when(projection.threadPayload(7, "T1", "C1", ts)).thenReturn(payload);
        var sent = Instant.ofEpochSecond(1700000000);
        var index = mock(ItemText.class);
        var parts = new SlackParts(
                selections,
                teams,
                projection,
                json,
                mock(ChannelReaders.class),
                Clock.fixed(sent.plusSeconds(5), ZoneOffset.UTC),
                mock(SlackFiles.class),
                index);
        var address = ItemParts.Address.item("slack.thread", "5").parts(PartType.COMMENT);
        var opened = ReadingContract.open(parts, access, address);
        var writer = new PersonIdentity(9, "UHIDDEN", "T1");
        assertThat(opened.writers()).containsExactly(writer);
        var part = opened.value().parts().getFirst();
        assertThat(part.content()).isEqualTo("Ask @someone about the deadline.");
        assertThat(part.ref()).isEqualTo(ItemContent.PartRef.of(PartType.COMMENT, ts));
        assertThat(part.by()).isEqualTo(new ItemContent.Written(writer, null, sent));
        assertThat(part.version()).isEqualTo(opened.value().version());
        parts.changed(new SlackThreadMessages.Changed(7, 21, selection));
        verify(index)
                .stored(
                        any(),
                        eq(PartType.COMMENT),
                        eq(opened.value().version()),
                        anyList(),
                        eq(Map.of(ts, part.content())));
    }

    private static final String ROOT = "1790000000.000001";
    private static final String REPLY = "1790000000.000002";
    private static final String OTHER = "1790000001.000001";
    private static final String ANSWER = "1790000001.000002";
    private static final String EVERYBODY = "1790000003.000001";
    private static final String HIDDEN = "1790000002.000001";
    private static final String OLD = "1700000000.000001";
    private final SlackAccess selections = mock();
    private final MessageTeams teams = mock();
    private final ThreadProjection projection = mock();
    private final ObjectMapper json = new ObjectMapper();
    private final SlackParts parts = new SlackParts(
            selections,
            teams,
            projection,
            json,
            mock(),
            Clock.fixed(Instant.ofEpochSecond(1790000010), ZoneOffset.UTC),
            mock(),
            mock());

    @Test
    void theTalkOfAThreadIsItsChannel() {
        ItemAccess<SlackAccess.Scope> access = mock();
        var reader = new AccessRule.Reader(7, 21, 0, "https://slack.com", new ConnectionVersion(3, 4), Set.of());
        when(access.parameters()).thenReturn(new SlackAccess.Scope(reader, new AccessRule.Request("SHARED", Set.of())));
        when(access.permitted()).thenReturn(Optional.of(Set.of("41", "42", "44")));
        var unknownBot = messageUse(new WorkspaceConnectionRef(IntegrationKind.SLACK, 7, "T1", 21));
        var team = unknownBot.allowed().orElseThrow();
        when(teams.findUse(7, 21))
                .thenReturn(new MessageUse(
                        new MessageTeam(7, team.teamId(), "UBOT", team.connection(), team.since()), false));
        var own = thread(41, ROOT, "Which limit?", REPLY);
        when(selections.list(access, 41, 0, 1)).thenReturn(List.of(own));
        var inChannel = List.of(
                thread(43, HIDDEN, "Not permitted"), thread(42, OTHER, "Deploy is done"), own, thread(44, OLD, "Old"));
        when(selections.channel(eq(access), eq("C1"), anyInt())).thenReturn(inChannel);
        // Hephaestus answered in the other thread, and to everybody.
        when(selections.own(eq(7L), eq(21L), eq(Set.of(41L, 42L)), anyInt()))
                .thenReturn(List.of(
                        new SlackAccess.Own(42, EVERYBODY, EVERYBODY, true, "The release is out"),
                        new SlackAccess.Own(42, ANSWER, OTHER, false, "It took a minute")));

        var address = ItemParts.Address.item(ThreadEvents.THREAD.value(), "41").parts(PartType.COMMENT);
        assertThat(parts.messages(access, address).orElseThrow().messages())
                .extracting(
                        ItemParts.Posted::item,
                        ItemParts.Posted::thread,
                        ItemParts.Posted::id,
                        ItemParts.Posted::top,
                        ItemParts.Posted::text)
                .containsExactly(
                        tuple("41", ROOT, ROOT, true, "Which limit?"),
                        tuple("41", ROOT, REPLY, false, "reply"),
                        tuple("42", OTHER, OTHER, true, "Deploy is done"),
                        tuple("42", EVERYBODY, EVERYBODY, true, "The release is out"),
                        tuple("42", OTHER, ANSWER, false, "It took a minute"));
        assertThat(parts.messages(access, address).orElseThrow().messages())
                .filteredOn(message -> message.writer().subject().equals("UBOT"))
                .extracting(ItemParts.Posted::id)
                .containsExactly(EVERYBODY, ANSWER);

        when(teams.findUse(7, 21)).thenReturn(unknownBot);
        assertThat(parts.messages(access, address).orElseThrow().messages())
                .extracting(ItemParts.Posted::id)
                .containsExactly(ROOT, REPLY, OTHER);

        when(selections.list(any(), eq(41L), anyInt(), anyInt())).thenReturn(List.of());
        assertThat(parts.messages(access, address)).isEmpty();
    }

    @Test
    void aThreadWithAMessageLeftOutIsNotWhole() {
        ItemAccess<SlackAccess.Scope> access = mock();
        var reader = new AccessRule.Reader(7, 21, 0, "https://slack.com", new ConnectionVersion(3, 4), Set.of());
        when(access.parameters()).thenReturn(new SlackAccess.Scope(reader, new AccessRule.Request("SHARED", Set.of())));
        when(teams.findUse(7, 21))
                .thenReturn(messageUse(new WorkspaceConnectionRef(IntegrationKind.SLACK, 7, "T1", 21)));
        var own = thread(41, ROOT, "Which limit?");
        when(selections.list(access, 41, 0, 1)).thenReturn(List.of(own));
        when(selections.channel(eq(access), eq("C1"), anyInt())).thenReturn(List.of(own));
        var comments = ItemParts.Address.item(ThreadEvents.THREAD.value(), "41").parts(PartType.COMMENT);
        var listing = new ItemParts.Search(comments, "", new ItemParts.Page(0, 10));

        var whole = (ItemParts.Content) parts.open(access, comments);
        assertThat(whole.gap()).isEmpty();
        assertThat(parts.query(access, listing).completeAt())
                .contains(whole.value().version());
        assertThat(parts.messages(access, comments).orElseThrow().complete()).containsExactly("41");

        // The stored thread keeps such a message as a marker without its time and without its author.
        var stored = json.createObjectNode().put("truncated", false);
        var messages = stored.putArray("messages");
        messages.addObject().put("ts", ROOT).put("author", "U1").put("text", "Which limit?");
        messages.addObject().put("text", "A message is left out.");
        when(projection.threadPayload(7, "T1", "C1", ROOT)).thenReturn(stored);
        var rest = (ItemParts.Content) parts.open(access, comments);
        assertThat(rest.gap()).contains(ItemParts.Gap.INCOMPLETE);
        assertThat(rest.missing()).as("the gap says neither who nor why").isEmpty();
        assertThat(rest.value().parts()).extracting(ItemContent.Part::content).containsExactly("Which limit?");
        assertThat(rest.writers()).containsExactly(new PersonIdentity(3, "U1", "T1"));
        var listed = parts.query(access, listing);
        assertThat(listed.completeAt()).isEmpty();
        assertThat(listed.gap()).contains(ItemParts.Gap.INCOMPLETE);
        assertThat(listed.items()).hasSize(1);
        var told = parts.messages(access, comments).orElseThrow();
        assertThat(told.complete()).isEmpty();
        assertThat(told.messages()).extracting(ItemParts.Posted::id).containsExactly(ROOT);
    }

    private Selection thread(long item, String root, String text, String... replies) {
        when(projection.threadReadability(7, "T1", "C1", root)).thenReturn(ThreadProjection.ThreadReadability.READABLE);
        var payload = json.createObjectNode().put("truncated", false);
        var messages = payload.putArray("messages");
        messages.addObject().put("ts", root).put("author", "U1").put("text", text);
        for (String reply : replies)
            messages.addObject().put("ts", reply).put("author", "U2").put("text", "reply");
        when(projection.threadPayload(7, "T1", "C1", root)).thenReturn(payload);
        return new Selection(item, 3, "T1", "C1", root, root, true, true);
    }
}

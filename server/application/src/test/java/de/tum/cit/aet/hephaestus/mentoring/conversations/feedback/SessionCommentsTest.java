package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.commands.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Finding;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Transport;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.queries.ObservedItems;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationAddress;
import de.tum.cit.aet.hephaestus.mentoring.conversations.provenance.ProvenanceSigner;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.OnWork;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.RefusedRequests.Refusal;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionDeliveries;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.findings.contract.AdmittedFindings.Said;
import de.tum.cit.aet.hephaestus.reviews.runs.DeliveryTarget;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackReviews;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

@Tag("unit")
class SessionCommentsTest {
    private final IntegrationActions actions = mock();
    private final ObservedItems items = mock();
    private final ItemSends sends = mock();
    private final PointsOnWork points = mock();
    private final FeedbackReviews reviews = mock();
    private final ProvenanceSigner signer = mock();
    private final ConnectionClients clients = mock();
    private final SessionDeliveries deliveries = mock();
    private final SilentModeQuery silentMode = mock();
    private final ConversationAddress conversation = mock();
    private final SessionComments comments = new SessionComments(
            actions,
            clients,
            items,
            sends,
            points,
            reviews,
            deliveries,
            signer,
            Clock.systemUTC(),
            mock(),
            conversation,
            silentMode);
    private final Principal owner = new Principal(1, 2, 3, "notebook", "team", "bot");
    private final Integration.State seen =
            new Integration.State(new ProviderVersion("head"), "readers", "last", "open");
    private final Optional<String> thread = Optional.of("t");
    private final Cause cause = new Cause(new Receiver(1, 2), Optional.empty(), "question", Instant.EPOCH);
    private final Location location = new Location("reply-id", "t");
    private final ItemSends.Send send = new ItemSends.Send(
            "correction",
            Sessions.shared(4),
            Intent.Kind.TELL,
            List.of(),
            List.of(),
            3,
            "Corrected answer.",
            List.of(),
            Map.of(),
            Set.of());

    /** A disconnected connection or a stopped workspace refuses the client. The page of a check still opens. */
    @Test
    void shouldShowNoCommentWhenTheConnectionOfTheWorkCannotBeRead() {
        when(items.selected(1, 4)).thenReturn(Optional.of(new ObservedItems.Selected("notebook", Optional.of(2L))));
        when(actions.installed("notebook")).thenReturn(true);
        when(clients.open(new Receiver(1, 2))).thenThrow(new SecurityException("The connection is not active"));

        assertThat(comments.delivered(1, 4)).isEmpty();
    }

    @Test
    void shouldTellInAToolOnlyThatTheAppHasFeedback() {
        var receipt = UUID.randomUUID();
        when(conversation.of(1, receipt)).thenReturn("https://heph.example/w/acme/conversation?entry=1");
        when(items.noun(1, 4)).thenReturn("pull request");
        comments.startMessage(1, 7, receipt, 4, Instant.EPOCH);
        verify(actions)
                .startMessage(
                        1,
                        7,
                        receipt,
                        "I have feedback for you on a pull request. Read it in Hephaestus: https://heph.example/w/acme/conversation?entry=1",
                        Instant.EPOCH);
        when(items.noun(1, 4)).thenReturn("issue");
        comments.startMessage(1, 7, receipt, 4, Instant.EPOCH);
        verify(actions)
                .startMessage(eq(1L), eq(7L), eq(receipt), startsWith("I have feedback for you on an issue."), any());
    }

    @Test
    void distinguishesTheDeclaredReplyFromACorrectionUsingTheSameProviderCall() {
        var receiver = new Receiver(1, 2);
        var transport = mock(Transport.class);
        when(transport.principal()).thenReturn(owner);
        var client = new ConnectionClient(receiver, transport, Set.of());
        when(clients.open(receiver)).thenReturn(client);
        when(items.selected(1, 4)).thenReturn(Optional.of(new ObservedItems.Selected("notebook", Optional.of(2L))));
        when(actions.installed("notebook")).thenReturn(true);
        when(actions.current(client, "4", Optional.empty())).thenReturn(Optional.of(seen));
        when(actions.available(client))
                .thenReturn(List.of(
                        new IntegrationActions.Offered("note.answer", Integration.Operation.REPLY, "Answer.", true)));
        when(actions.own(client, "4", "note.answer", seen))
                .thenReturn(List.of(new IntegrationActions.Own("k", "note.answer", Instant.EPOCH, thread, "Earlier.")));
        var offered = comments.offers(1, 4);
        assertThat(offered).extracting(OnWork.Offer::name).containsExactly("note.answer", "correct");
        assertThat(offered)
                .extracting(OnWork.Offer::operation)
                .containsExactly(Optional.of(Integration.Operation.REPLY), Optional.empty());
    }

    @Test
    void showsTheConfirmedRootOnlyWhileItsReceiptAndLivePreviewStillAgree() {
        var receiver = new Receiver(1, 2);
        var transport = mock(Transport.class);
        when(transport.principal()).thenReturn(owner);
        var client = new ConnectionClient(receiver, transport, Set.of());
        when(clients.open(receiver)).thenReturn(client);
        when(items.selected(1, 4)).thenReturn(Optional.of(new ObservedItems.Selected("notebook", Optional.of(2L))));
        when(actions.installed("notebook")).thenReturn(true);
        when(actions.current(client, "4", Optional.empty())).thenReturn(Optional.of(seen));
        when(actions.available(client))
                .thenReturn(List.of(
                        new IntegrationActions.Offered("comment", Integration.Operation.COMMENT, "Comment.", true),
                        new IntegrationActions.Offered("reply", Integration.Operation.REPLY, "Reply.", true)));
        var covered = Set.of(
                new Finding(UUID.randomUUID().toString(), UUID.randomUUID().toString(), seen.version()));
        var source = new IntegrationActions.Source(
                owner,
                cause,
                "session",
                "first",
                "4",
                Optional.empty(),
                seen,
                "comment",
                "first",
                false,
                List.of(covered));
        var original = new IntegrationActions.Original(source, new Location("100", "6:7"), covered);
        var entry = new EntryKey(UUID.randomUUID(), "33", Place.WORK);
        var intent = new Intent(
                "first",
                send.by(),
                Intent.Kind.TELL,
                List.of(entry),
                List.of(),
                List.of(),
                2,
                Intent.State.CONFIRMED,
                null,
                "100");
        when(sends.confirmed(1, 4)).thenReturn(List.of(intent));
        when(actions.confirmedMessage(owner, "4", "reply", "first"))
                .thenReturn(Optional.of(new IntegrationActions.Original(source, location, covered)))
                .thenReturn(Optional.of(original));
        when(actions.preview(client, original, seen))
                .thenReturn(Optional.of("Earlier."))
                .thenReturn(Optional.empty());
        assertThat(comments.delivered(1, 4)).isEmpty();
        assertThat(comments.delivered(1, 4))
                .containsExactly(new SessionComments.Comment("100", "Earlier.", original, intent, true));
        assertThat(comments.delivered(1, 4)).isEmpty();
    }

    @BeforeEach
    void prepare() {
        when(silentMode.allowsSendFor(any())).thenReturn(true);
        var descriptor = mock(ItemDescriptor.class);
        when(items.actionTarget(owner, 4)).thenReturn(Optional.of(descriptor));
        when(descriptor.providerVersion(new ItemVersion("reviewed", null))).thenReturn(new ProviderVersion("head"));
        when(descriptor.providerVersion(new ItemVersion("head", null))).thenReturn(new ProviderVersion("head"));
        when(points.hold(1, List.of())).thenReturn(new PointsOnWork.Points(Map.of(), Map.of()));
        when(sends.notAllowed(eq(1L), eq(4L), eq(send), anyString()))
                .thenReturn(new Answer.Refused<>(Answer.Reason.NOT_ALLOWED, 4, List.of()));
        var signature = mock(ProvenanceSigner.Signed.class);
        when(signature.jws()).thenReturn("signature");
        when(signer.sign(any(), anyString(), isNull(), any())).thenReturn(signature);
        when(sends.send(1, 4, send, Map.of())).thenReturn(new Answer.Done<>(4, mock(Intent.class)));
    }

    @Test
    void shouldAnswerARefusedRequestWithASignedReplyInItsThread() {
        var asked = new Refusal("asked:GITHUB:44", "t", Instant.EPOCH, "no practice reviews it.");
        var fixed = new ItemSends.Send(
                asked.id(),
                Sessions.shared(4),
                Intent.Kind.TELL,
                List.of(),
                List.of("thread:t"),
                3,
                "No review.",
                List.of(),
                Map.of(),
                Set.of());
        var reply = new IntegrationActions.Offered("note.answer", Integration.Operation.REPLY, "Answer.", true);
        var current = new OnWork.Current(owner, 4, thread, seen, List.of(reply), Set.of(), "");
        when(sends.send(1, 4, fixed))
                .thenReturn(new Answer.Refused<>(Answer.Reason.STALE, 4, List.of()))
                .thenReturn(new Answer.Done<>(4, mock(Intent.class)));

        assertThat(comments.answer(current, asked, "No review.", 3)).isEqualTo("STALE");
        verify(actions, never()).enqueue(any(), any(), isNull(), isNull(), any());

        assertThat(comments.answer(current, asked, "No review.", 3)).isNull();
        var sent = ArgumentCaptor.forClass(IntegrationActions.Source.class);
        verify(actions)
                .enqueue(
                        sent.capture(),
                        eq(new ActionInput.Reply(
                                new ActionInput.Address("4", thread), "No review.", Optional.of("signature"))),
                        isNull(),
                        isNull(),
                        any());
        assertThat(sent.getValue().action()).isEqualTo("note.answer");
        assertThat(sent.getValue().decision()).isEqualTo(asked.id());
        assertThat(sent.getValue().cause().at()).isEqualTo(Instant.EPOCH);
    }

    private void receipt(Integration.State original, Optional<String> where, String author, Intent.State state) {
        var source = new IntegrationActions.Source(
                owner, cause, "session", "answer", "4", where, original, "reply", "answer", false, List.of(Set.of()));
        when(actions.confirmedMessage(owner, "4", "edit", "answer"))
                .thenReturn(Optional.of(new IntegrationActions.Original(source, location, Set.of())));
        var saved = new Intent(
                "answer", author, Intent.Kind.TELL, List.of(), List.of(), List.of(), 2, state, null, "reply-id");
        when(sends.hold(1, 4, "answer")).thenReturn(Optional.of(saved));
    }

    private Answer<Intent> attempt() {
        var offer = new IntegrationActions.Offered("edit", Integration.Operation.EDIT, "Correct an answer.", false);
        var current = new OnWork.Current(owner, 4, thread, seen, List.of(offer), Set.of(), "first");
        return ScopedValue.where(OnWork.CURRENT, current)
                .call(() -> comments.send(1, 4, send, "edit", Map.of("thread", "t", "originalKey", "answer"), null));
    }

    @Test
    void editedQuestionCanOnlyChangeItsConfirmedAnswer() {
        var first = UUID.randomUUID();
        var event = UUID.randomUUID();
        var key = "reply:" + first;
        var answer = new ItemSends.Send(
                "reply:" + event,
                Sessions.shared(4),
                Intent.Kind.TELL,
                List.of(),
                List.of(),
                3,
                "The corrected answer.",
                List.of(),
                Map.of(),
                Set.of());
        var reply = new IntegrationActions.Offered("reply", Integration.Operation.REPLY, "Answer.", false);
        var edit = new IntegrationActions.Offered("edit", Integration.Operation.EDIT, "Correct.", false);
        var current = new OnWork.Current(owner, 4, thread, seen, List.of(reply, edit), Set.of(), "first");
        when(deliveries.question(1, 4, 2, event, new MessageId("m"), "t", new ProviderVersion("head")))
                .thenReturn(Optional.of(
                        new SessionDeliveries.Question(event, "edited", Optional.of(first), Optional.empty())));
        when(sends.notAllowed(eq(1L), eq(4L), eq(answer), anyString()))
                .thenReturn(new Answer.Refused<>(Answer.Reason.NOT_ALLOWED, 4, List.of()));
        var inputs = Map.of("message", "m", "thread", "t", "text", answer.text());
        var bound = ScopedValue.where(OnWork.CURRENT, current);
        assertThat(bound.call(() -> comments.send(1, 4, answer, "reply", inputs, null)))
                .isInstanceOf(Answer.Refused.class);
        verify(actions, never()).enqueue(any(), any(), isNull(), isNull(), any());
        var source = new IntegrationActions.Source(
                owner, cause, "session", key, "4", thread, seen, "reply", key, false, List.of(Set.of()));
        when(actions.confirmedMessage(owner, "4", "edit", key))
                .thenReturn(Optional.of(new IntegrationActions.Original(source, location, Set.of())));
        var saved = new Intent(
                key,
                Sessions.shared(4),
                Intent.Kind.TELL,
                List.of(),
                List.of(),
                List.of(),
                2,
                Intent.State.CONFIRMED,
                null,
                "reply-id");
        when(sends.hold(1, 4, key)).thenReturn(Optional.of(saved));
        when(sends.send(1, 4, answer, Map.of())).thenReturn(new Answer.Done<>(4, saved));
        assertThat(bound.call(() -> comments.send(1, 4, answer, "reply", inputs, null)))
                .isInstanceOf(Answer.Done.class);
        var sent = ArgumentCaptor.forClass(IntegrationActions.Source.class);
        verify(actions)
                .enqueue(
                        sent.capture(),
                        eq(new ActionInput.Edit(
                                new ActionInput.Address("4", thread),
                                key,
                                location,
                                answer.text(),
                                Optional.of("signature"))),
                        isNull(),
                        isNull(),
                        any());
        assertThat(sent.getValue().action()).isEqualTo("edit");
        assertThat(sent.getValue().cause().id()).isEqualTo("edited");
    }

    @Test
    void shouldBindTheFindingOfTheReviewedVersionToTheComment() {
        var entry = new EntryKey(UUID.randomUUID(), "33", Place.WORK);
        var check = UUID.randomUUID();
        var finding = UUID.randomUUID();
        var review = UUID.randomUUID();
        var said = new Said(
                check, finding, review, Instant.EPOCH, 5, 33L, "AUTHOR", true, "MAJOR", "words", null, null, List.of());
        var message = new ItemSends.Send(
                "first",
                Sessions.shared(4),
                Intent.Kind.TELL,
                List.of(entry),
                List.of(),
                3,
                "Describe the expected result.",
                List.of(),
                Map.of(),
                Set.of());
        var offer = new IntegrationActions.Offered("comment", Integration.Operation.COMMENT, "Comment.", false);
        var current = new OnWork.Current(owner, 4, Optional.empty(), seen, List.of(offer), Set.of(), "first");
        var target = mock(DeliveryTarget.class);
        when(target.itemId()).thenReturn(4L);
        when(target.itemVersion()).thenReturn("reviewed");
        when(reviews.target(1, review)).thenReturn(Optional.of(target));
        when(points.hold(1, List.of(entry)))
                .thenReturn(new PointsOnWork.Points(
                        Map.of(entry, new PointsOnWork.Point(said, "practice", false)), Map.of()));
        when(sends.notAllowed(eq(1L), eq(4L), eq(message), anyString()))
                .thenReturn(new Answer.Refused<>(Answer.Reason.NOT_ALLOWED, 4, List.of()));
        var placed = ScopedValue.where(OnWork.CURRENT, current)
                .call(() -> comments.send(1, 4, message, "comment", Map.of("place", "passage"), null));
        assertThat(placed).isInstanceOf(Answer.Refused.class);
        when(sends.send(1, 4, message, Map.of(entry, finding))).thenReturn(new Answer.Done<>(4, mock(Intent.class)));
        var answer = ScopedValue.where(OnWork.CURRENT, current)
                .call(() -> comments.send(1, 4, message, "comment", Map.of(), null));
        assertThat(answer).isInstanceOf(Answer.Done.class);
        var source = ArgumentCaptor.forClass(IntegrationActions.Source.class);
        verify(actions).enqueue(source.capture(), any(), isNull(), isNull(), any());
        assertThat(source.getValue().findings())
                .containsExactly(
                        Set.of(new Finding(check.toString(), finding.toString(), new ProviderVersion("head"))));
    }

    @Test
    void correctionMustReplyToTheConfirmedRootWithTheSameFinding() {
        var entry = new EntryKey(UUID.randomUUID(), "33", Place.WORK);
        var check = UUID.randomUUID();
        var finding = UUID.randomUUID();
        var correction = new ItemSends.Send(
                "correction",
                send.by(),
                Intent.Kind.TAKE_BACK,
                List.of(entry),
                List.of(),
                3,
                send.text(),
                List.of(),
                Map.of(entry, send.text()),
                Set.of());
        when(sends.notAllowed(eq(1L), eq(4L), eq(correction), anyString()))
                .thenReturn(new Answer.Refused<>(Answer.Reason.NOT_ALLOWED, 4, List.of()));
        when(sends.send(1, 4, correction, Map.of())).thenReturn(new Answer.Done<>(4, mock(Intent.class)));
        var covered = Set.of(new Finding(check.toString(), finding.toString(), new ProviderVersion("head")));
        var source = new IntegrationActions.Source(
                owner,
                cause,
                "session",
                "first",
                "4",
                Optional.empty(),
                seen,
                "comment",
                "first",
                false,
                List.of(covered));
        var root = new Location("t", "6:7");
        var offer = new IntegrationActions.Offered("reply", Integration.Operation.REPLY, "Reply.", true);
        var current = new OnWork.Current(owner, 4, thread, seen, List.of(offer), Set.of(), "first");
        var inputs = Map.of("thread", "t", "originalKey", "first", "text", send.text());
        var scope = ScopedValue.where(OnWork.CURRENT, current);
        var saved = new Intent(
                "first",
                send.by(),
                Intent.Kind.TELL,
                List.of(entry),
                List.of(),
                List.of(),
                2,
                Intent.State.CONFIRMED,
                null,
                "t");
        var unrelated = new Intent(
                "first",
                send.by(),
                Intent.Kind.TELL,
                List.of(new EntryKey(UUID.randomUUID(), "33", Place.WORK)),
                List.of(),
                List.of(),
                2,
                Intent.State.CONFIRMED,
                null,
                "t");
        when(sends.hold(1, 4, "first")).thenReturn(Optional.of(unrelated)).thenReturn(Optional.of(saved));
        when(actions.confirmedMessage(owner, "4", "reply", "first"))
                .thenReturn(Optional.of(new IntegrationActions.Original(source, location, covered)))
                .thenReturn(Optional.of(new IntegrationActions.Original(source, root, Set.of())))
                .thenReturn(Optional.of(new IntegrationActions.Original(source, root, covered)));
        assertThat(scope.call(() -> comments.send(1, 4, correction, "correct", inputs, null)))
                .isInstanceOf(Answer.Refused.class);
        assertThat(scope.call(() -> comments.send(1, 4, correction, "correct", inputs, null)))
                .isInstanceOf(Answer.Refused.class);
        assertThat(scope.call(() -> comments.send(1, 4, correction, "correct", inputs, null)))
                .isInstanceOf(Answer.Refused.class);
        assertThat(scope.call(() -> comments.send(1, 4, correction, "correct", inputs, null)))
                .isInstanceOf(Answer.Done.class);
        var posted = ArgumentCaptor.forClass(IntegrationActions.Source.class);
        var reply = ArgumentCaptor.forClass(ActionInput.Reply.class);
        verify(actions).enqueue(posted.capture(), reply.capture(), isNull(), isNull(), any());
        verify(points, never()).hold(1, List.of(entry));
        assertThat(posted.getValue().findings()).containsExactly(covered);
        assertThat(posted.getValue().action()).isEqualTo("reply");
        assertThat(posted.getValue().cause()).isEqualTo(cause);
        assertThat(reply.getValue().address().thread()).contains("t");
        assertThat(reply.getValue().text()).isEqualTo(send.text());
    }

    @Test
    void correctsAnAnswerWithoutFindingsOnItsOwnReceipt() {
        receipt(seen, thread, send.by(), Intent.State.CONFIRMED);
        assertThat(attempt()).isInstanceOf(Answer.Done.class);
        var source = ArgumentCaptor.forClass(IntegrationActions.Source.class);
        var edit = ArgumentCaptor.forClass(ActionInput.Edit.class);
        verify(actions).enqueue(source.capture(), edit.capture(), isNull(), isNull(), any());
        assertThat(source.getValue().cause()).isEqualTo(cause);
        assertThat(edit.getValue().originalKey()).isEqualTo("answer");
        assertThat(edit.getValue().message()).isEqualTo(location);
        assertThat(edit.getValue().text()).isEqualTo(send.text());
        assertThat(edit.getValue().provenance()).contains("signature");
    }

    @Test
    void refusesMissingUnconfirmedPrivateMovedAndStaleAnswers() {
        assertThat(attempt()).isInstanceOf(Answer.Refused.class);
        receipt(seen, thread, send.by(), Intent.State.UNCERTAIN);
        assertThat(attempt()).isInstanceOf(Answer.Refused.class);
        receipt(seen, thread, "someone-else", Intent.State.CONFIRMED);
        assertThat(attempt()).isInstanceOf(Answer.Refused.class);
        receipt(seen, Optional.of("other"), send.by(), Intent.State.CONFIRMED);
        assertThat(attempt()).isInstanceOf(Answer.Refused.class);
        receipt(
                new Integration.State(new ProviderVersion("old"), "readers", "last", "open"),
                thread,
                send.by(),
                Intent.State.CONFIRMED);
        assertThat(attempt()).isInstanceOf(Answer.Refused.class);
        receipt(
                new Integration.State(new ProviderVersion("head"), "others", "last", "open"),
                thread,
                send.by(),
                Intent.State.CONFIRMED);
        assertThat(attempt()).isInstanceOf(Answer.Refused.class);
        verify(actions, never()).enqueue(any(), any(), any(), any(), any());
    }

    /** The place is the decision of the turn. The question stays the authority for it. */
    @Test
    void answersInAnotherThreadAndForEverybodyOnlyWhereTheToolCan() {
        var event = UUID.randomUUID();
        var answer = new ItemSends.Send(
                "reply:" + event,
                Sessions.shared(4),
                Intent.Kind.TELL,
                List.of(),
                List.of(),
                3,
                "The release is out.",
                List.of(),
                Map.of(),
                Set.of());
        when(deliveries.question(1, 4, 2, event, new MessageId("m"), "asked", new ProviderVersion("head")))
                .thenReturn(Optional.of(
                        new SessionDeliveries.Question(event, "asked", Optional.empty(), Optional.empty())));
        when(sends.notAllowed(eq(1L), eq(4L), eq(answer), anyString()))
                .thenReturn(new Answer.Refused<>(Answer.Reason.NOT_ALLOWED, 4, List.of()));
        when(sends.send(1, 4, answer, Map.of())).thenReturn(new Answer.Done<>(4, mock(Intent.class)));
        var inputs = Map.of("message", "m", "thread", "t", "question", "asked", "reach", "TOP", "text", answer.text());
        for (var reach : List.of(Set.<ActionInput.Reach>of(), Set.of(ActionInput.Reach.TOP))) {
            var reply = new IntegrationActions.Offered("reply", Integration.Operation.REPLY, "Answer.", false, reach);
            var current = new OnWork.Current(owner, 4, thread, seen, List.of(reply), Set.of(), "first");
            var result = ScopedValue.where(OnWork.CURRENT, current)
                    .call(() -> comments.send(1, 4, answer, "reply", inputs, null));
            if (reach.isEmpty()) {
                assertThat(result).isInstanceOf(Answer.Refused.class);
                verify(actions, never()).enqueue(any(), any(), isNull(), isNull(), any());
            } else assertThat(result).isInstanceOf(Answer.Done.class);
        }
        verify(actions)
                .enqueue(
                        any(),
                        eq(new ActionInput.Reply(
                                new ActionInput.Address("4", thread),
                                answer.text(),
                                Optional.of("signature"),
                                ActionInput.Reach.TOP)),
                        isNull(),
                        isNull(),
                        any());
    }

    @Test
    void asksForOneRepairThenSignsAndStoresOnlyTheTextWithReadableLinks() {
        var event = UUID.randomUUID();
        var visible = "https://work.example.test/decisions/4";
        var hidden = "https://work.example.test/decisions/5";
        var answer = new ItemSends.Send(
                "reply:" + event,
                Sessions.shared(4),
                Intent.Kind.TELL,
                List.of(),
                List.of(),
                3,
                "[Decision](" + visible + ") and [details](" + hidden + ").",
                List.of(),
                Map.of(),
                Set.of());
        var reply = new IntegrationActions.Offered("reply", Integration.Operation.REPLY, "Answer.", false);
        var inputs = Map.of("message", "m", "thread", "t", "text", answer.text());
        when(deliveries.question(1, 4, 2, event, new MessageId("m"), "t", new ProviderVersion("head")))
                .thenReturn(
                        Optional.of(new SessionDeliveries.Question(event, "asked", Optional.empty(), Optional.empty())))
                .thenReturn(Optional.of(new SessionDeliveries.Question(
                        event, "asked", Optional.empty(), Optional.of(CanonicalDigest.sha256Hex("first")))));
        when(sends.notAllowed(eq(1L), eq(4L), eq(answer), anyString()))
                .thenAnswer(call -> new Answer.Refused<>(
                        Answer.Reason.NOT_ALLOWED, 4, List.of(), call.getArgument(3, String.class)));
        var initial = new OnWork.Current(owner, 4, thread, seen, List.of(reply), Set.of(visible), "first");
        var refused = ScopedValue.where(OnWork.CURRENT, initial)
                .call(() -> comments.send(1, 4, answer, "reply", inputs, null));
        assertThat(((Answer.Refused<?>) refused).why()).contains(hidden).doesNotContain(visible);
        verify(actions, never()).enqueue(any(), any(), isNull(), isNull(), any());
        verify(deliveries).refused(1, 4, event, "first");
        var retry = new OnWork.Current(owner, 4, thread, seen, List.of(reply), Set.of(visible), "second");
        when(sends.send(eq(1L), eq(4L), any(), eq(Map.of()))).thenReturn(new Answer.Done<>(4, mock(Intent.class)));
        var result =
                ScopedValue.where(OnWork.CURRENT, retry).call(() -> comments.send(1, 4, answer, "reply", inputs, null));
        assertThat(result).isInstanceOf(Answer.Done.class);
        var stored = ArgumentCaptor.forClass(ItemSends.Send.class);
        verify(sends).send(eq(1L), eq(4L), stored.capture(), eq(Map.of()));
        var text = stored.getValue().text();
        assertThat(text).contains(visible, "details").doesNotContain(hidden);
        verify(signer).sign(any(), eq(text), isNull(), any());
        verify(actions)
                .enqueue(
                        any(),
                        eq(new ActionInput.Reply(new ActionInput.Address("4", thread), text, Optional.of("signature"))),
                        isNull(),
                        isNull(),
                        any());
    }
}

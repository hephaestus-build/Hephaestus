package de.tum.cit.aet.hephaestus.context.actions.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.actions.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.context.actions.spi.IntegrationActions.Source;
import de.tum.cit.aet.hephaestus.context.actions.spi.SendPermission;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionTools;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DeliveryId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DirectMessagePermission;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Finding;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Note;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.NotebookProvider;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.NotebookProvider.Message;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.NotebookProvider.Write;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class IntegrationCourseTest implements Requests.Transport, IntegrationActions.Authority, ItemReads.Grants {
    private static final Receiver RECEIVER = new Receiver(1, 2);
    private static final Principal OWNER = new Principal(1, 2, 3, "notebook", "book", "bot");
    private static final Finding FINDING = new Finding("finding1", new ProviderVersion("v1"));
    private static final Integration.State SEEN =
            new Integration.State(new ProviderVersion("v1"), "team", "latest", "open");
    private static final Location COMMENT = new Location("comment", "paragraph");
    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private final ObjectMapper mapper = new ObjectMapper();
    private final NotebookProvider provider = new NotebookProvider(new HashMap<>());
    private final Map<Location, String> live = new HashMap<>();
    private final Map<String, Location> remote = new HashMap<>();
    private final List<Object> events = new ArrayList<>();
    private final AgentActionRepository rows = mock(AgentActionRepository.class);
    private final ConnectionTools connections = mock(ConnectionTools.class);
    private SendPermission.Answer shared = SendPermission.Answer.FREE;
    private SendPermission.Answer reviews = SendPermission.Answer.FREE;
    private final OutboundEgressGuard egress = mock(OutboundEgressGuard.class);
    private final AgentActions queue = mock(AgentActions.class);
    private final DirectMessagePermission permission = mock(DirectMessagePermission.class);
    private final IntegrationActions.Authority personal = mock(IntegrationActions.Authority.class);
    private final ConnectionClients clients = mock(ConnectionClients.class);
    private final SyncConnections pauses = mock(SyncConnections.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final IntegrationOutbox actions = new IntegrationOutbox(
            queue,
            rows,
            clients,
            connections,
            List.of(
                    switches(message -> shared),
                    switches(message -> message.findings() ? reviews : SendPermission.Answer.FREE)),
            egress,
            mapper,
            events::add,
            new StaticListableBeanFactory(Map.of("provider", provider.integration()))
                    .getBeanProvider(ActionDispatcher.Provider.class),
            List.of(this, personal),
            List.of(permission),
            pauses,
            meters);

    private static SendPermission switches(Function<SendPermission.Message, SendPermission.Answer> now) {
        return new SendPermission() {
            @Override
            public Answer ask(SendPermission.Message message) {
                return now.apply(message);
            }

            @Override
            public Answer hold(SendPermission.Message message) {
                return now.apply(message);
            }
        };
    }

    @BeforeEach
    void personalAuthority() {
        when(clients.open(OWNER)).thenReturn(client());
        when(clients.openForRemoval(OWNER)).thenReturn(client());
        when(personal.name()).thenReturn(IntegrationActions.PERSONAL);
    }

    private static final ScopedValue<Source> CHECKED = ScopedValue.newInstance();
    private boolean cannotRead;

    @Override
    public Optional<ScopedValue.Carrier> prepare(Source source) {
        if (cannotRead) throw new IllegalStateException("Receipt store unavailable");
        return Optional.of(ScopedValue.where(CHECKED, source));
    }

    private boolean readable = true;
    private boolean answering = true;

    @Override
    public boolean answering(Source source) {
        return answering;
    }

    private boolean loseAnswer;
    private int writes;

    @Override
    public Principal principal() {
        return OWNER;
    }

    @Override
    public String name() {
        return "session";
    }

    private ConnectionClient client() {
        return new ConnectionClient(RECEIVER, this, provider.reads());
    }

    @Override
    public boolean hold(Source source) {
        assertThat(CHECKED.get()).isEqualTo(source);
        return readable && source.authority().equals(name());
    }

    @Override
    public AccessRule.Reader check(AccessRule.Request request) {
        return new AccessRule.Reader(
                1,
                2,
                4,
                NotebookProvider.ORIGIN.toString(),
                new ConnectionVersion(1, 1),
                readable ? Set.of("author") : Set.of());
    }

    @Override
    public Optional<Set<String>> liveRestriction(AccessRule.Reader reader, AccessRule.Request request) {
        return Optional.empty();
    }

    @Override
    @SuppressWarnings("unchecked")
    public <Q, R> R read(Requests.Read<Q, R> operation, Q request) {
        if (operation == NotebookProvider.TEXT) return (R) Optional.ofNullable(live.get(request));
        if (operation != NotebookProvider.FIND) throw new AssertionError();
        return (R) Optional.ofNullable(remote.get(request));
    }

    @Override
    @SuppressWarnings("unchecked")
    public <Q, R> R change(Requests.Change<Q, R> operation, Q request) {
        writes++;
        if (operation == NotebookProvider.DIRECT) {
            assertThat(request).isEqualTo(new ActionInput.DirectMessage(4L, "author", "feedback"));
            return (R) new Location("reply-id", "channel");
        }
        if (operation == NotebookProvider.REMOVE) {
            remote.values().remove(request);
            if (loseAnswer) throw new IllegalStateException("Response lost");
            return (R) Boolean.TRUE;
        }
        var write = (Write) request;
        var location = operation == NotebookProvider.EDIT ? COMMENT : new Location(operation.operation(), "paragraph");
        remote.put(write.key(), location);
        if (loseAnswer) throw new IllegalStateException("Response lost");
        return (R) location;
    }

    private EventRouter.Route route(String event) {
        var observation = provider.translate(event).getFirst();
        var observed = new Observation.Observed(
                new Cause(RECEIVER, Optional.empty(), event, AT), Optional.of(new DeliveryId(event)), observation);
        var findings = observation
                .parent()
                .map(parent -> actions.findings(1, 2, "7", parent))
                .orElse(Set.of());
        return EventRouter.decide(
                        observed,
                        new EventRouter.Facts(
                                true,
                                readable,
                                Optional.empty(),
                                true,
                                false,
                                false,
                                true,
                                Optional.of(4L),
                                findings,
                                Set.of()))
                .getFirst();
    }

    private Source source(String action, boolean undo) {
        return new Source(
                OWNER,
                new Cause(RECEIVER, Optional.empty(), action.equals("comment") ? "opened" : "objection", AT),
                name(),
                "turn1",
                "7",
                Optional.empty(),
                SEEN,
                action,
                action,
                undo,
                List.of(Set.of(FINDING)));
    }

    private ActionResult send(Source source, boolean started) {
        return send(
                source,
                started,
                new Message(
                        "7",
                        Optional.empty(),
                        "comment",
                        COMMENT,
                        source.action().equals("react") ? "👀" : "text"));
    }

    @Test
    void settlementCarriesOnlyTheDecisionAndReceiptOfTheOwningWorkspace() {
        var id = UUID.randomUUID();
        var source = source("comment", false);
        var decision = Optional.of(mapper.writeValueAsString(source));
        when(rows.integrationDecision(1, id)).thenReturn(decision);
        when(rows.integrationDecision(2, id)).thenReturn(decision);
        var receipt = mapper.writeValueAsString(
                new IntegrationOutbox.Receipt(source, List.of(new IntegrationOutbox.Part(COMMENT, Set.of(FINDING)))));
        for (long workspace : List.of(2L, 1L)) {
            actions.holdOwner(new ActionRef(id, workspace, actions.kind(), source.id(false)));
            actions.ended(new ActionEnded(
                    id,
                    workspace,
                    actions.kind(),
                    source.id(false),
                    Wanted.PRESENT,
                    ActionState.DONE,
                    ActionStopReason.COMPLETED,
                    receipt,
                    null,
                    false));
        }
        assertThat(events)
                .containsExactly(
                        new IntegrationActions.Settling(1, "session", "turn1"),
                        new IntegrationActions.Settled(
                                1,
                                "session",
                                "turn1",
                                ActionState.DONE,
                                ActionStopReason.COMPLETED,
                                Optional.of(COMMENT.object())));
    }

    @Test
    void anActionWaitsOnlyWhileItsOwnConnectionIsPaused() {
        var raw = mapper.valueToTree(
                new IntegrationOutbox.Payload(source("comment", false), mapper.valueToTree(Map.of()), false, 0L));
        assertThat(actions.toolPaused(1L, raw)).isFalse();
        when(pauses.paused(1, 2)).thenReturn(true);
        assertThat(actions.toolPaused(1L, raw)).isTrue();
        assertThatThrownBy(() -> actions.toolPaused(2L, raw)).isInstanceOf(SecurityException.class);
    }

    /** An erasure waits for the removal of its comment, so a pause of the admin must not hold it. */
    @Test
    void aRemovalGoesOutThroughAPausedConnectionButWaitsForASuspendedOne() {
        open();
        confirmed("react");
        when(egress.deliveryAllowed("remove")).thenReturn(true);
        answering = false;
        var removal = source("react", true);
        var raw = mapper.valueToTree(new IntegrationOutbox.Payload(removal, mapper.valueToTree(Map.of()), false, 0L));
        when(pauses.paused(1, 2)).thenReturn(true);
        when(clients.open(OWNER)).thenThrow(new SecurityException("Inactive connection"));

        assertThat(actions.toolPaused(1L, raw)).isFalse();
        assertThat(send(removal, false)).isInstanceOf(ActionResult.Done.class);
        assertThat(remote).doesNotContainKey("react");

        when(pauses.suspended(1, 2)).thenReturn(true);
        assertThat(actions.toolPaused(1L, raw)).isTrue();
    }

    @Test
    void theDecisionAndTheTargetMustNameTheSameWorkAtEveryBoundary() {
        var source = source("comment", false);
        for (var wrong : List.of(
                new Message("other", Optional.empty(), "comment", COMMENT, "text"),
                new Message("7", Optional.of("another-thread"), "comment", COMMENT, "text"))) {
            assertThatThrownBy(() -> actions.enqueue(
                            source,
                            new ActionInput.Comment(
                                    new ActionInput.Address(wrong.item(), wrong.thread()), Optional.empty(), "text"),
                            4L,
                            null,
                            AT.plusSeconds(60)))
                    .isInstanceOf(SecurityException.class);
            assertThatThrownBy(() -> send(source, false, wrong)).isInstanceOf(SecurityException.class);
            assertThatThrownBy(() -> send(source.withdrawal(), false, wrong)).isInstanceOf(SecurityException.class);
        }
        assertThat(writes).isZero();
    }

    private ActionResult send(Source source, boolean started, Message target) {
        var raw = mapper.valueToTree(new IntegrationOutbox.Payload(
                source, mapper.valueToTree(target), source.action().equals("react"), 0L));
        return actions.execute(new ActionAttempt(
                UUID.randomUUID(),
                1L,
                actions.kind(),
                source.id(source.undo()),
                "marker",
                raw,
                1,
                1,
                started,
                false,
                null,
                proof -> actions.sourceIsCurrent(1L, raw, started) && proof.getAsBoolean(),
                null));
    }

    private void open() {
        provider.stored().put("7", new Note("7", "book", "author", "words", AT, "v1", true));
        when(egress.deliveryAllowed("integration")).thenReturn(true);
        when(connections.hold(OWNER)).thenReturn(true);
        for (var act : provider.integration().actions()) {
            when(egress.deliveryAllowed(act.binding().name())).thenReturn(true);
        }
    }

    private String confirmed(String action) {
        var source = source(action, false);
        var done = (ActionResult.Done) send(source, false);
        String result = Objects.requireNonNull(done.readbackRef());
        when(rows.confirmed(1, source.id(false))).thenReturn(Optional.of(result));
        when(rows.liveOriginal(1, source.id(false))).thenReturn(Optional.of(result));
        return result;
    }

    @Test
    void fullTextRequiresALiveReceiptAndTheSameLocationVersionAndAudience() {
        open();
        var receipt = confirmed("comment");
        when(rows.own(1, 2, "7")).thenReturn(List.of(receipt));
        var original = actions.confirmedMessage(OWNER, "7", "edit", "comment").orElseThrow();
        var client = client();
        String text = "a".repeat(120) + " last words";
        live.put(COMMENT, text);
        assertThat(actions.own(client, "7", "edit", SEEN).getFirst().text()).isEqualTo("a".repeat(120));
        assertThat(actions.preview(client, original, SEEN)).contains(text);
        var other = new IntegrationActions.Original(
                original.source(), new Location("reply", "paragraph"), original.findings());
        live.put(other.location(), "unrelated");
        assertThat(actions.preview(client, other, SEEN)).isEmpty();
        assertThat(actions.preview(
                        client, original, new Integration.State(new ProviderVersion("v2"), "team", "latest", "open")))
                .isEmpty();
        assertThat(actions.preview(
                        client, original, new Integration.State(new ProviderVersion("v1"), "other", "latest", "open")))
                .isEmpty();
        when(rows.liveOriginal(1, original.source().id(false))).thenReturn(Optional.empty());
        assertThat(actions.preview(client, original, SEEN)).isEmpty();
    }

    @Test
    void shouldFollowTheCommentThroughObjectionCorrectionAndLossOfAccess() {
        open();
        var links = new PartReads<>(provider.integration(), this, "read", mock());
        var target = ItemParts.Address.item("notebook.note", "7")
                .at("v1")
                .part(PartType.TEXT, "text")
                .at(de.tum.cit.aet.hephaestus.context.connections.integrations.Location.text("words"));
        var url = links.link(target).orElseThrow();
        assertThat(links.resolve(url)).contains(target);
        assertThat(links.resolve(URI.create("https://elsewhere.example/7?v1#words")))
                .isEmpty();
        assertThat(links.resolve(URI.create("https://notes.example/7?v1#gone"))).isEmpty();
        assertThat(route("opened").effect()).isEqualTo(EventRouter.Effect.REVIEW);
        String comment = confirmed("comment");
        when(rows.placements(1, 2, "7", "comment")).thenReturn(List.of(comment));
        var objection = route("objection");
        assertThat(objection.finding()).contains(FINDING);
        assertThat(objection.effect()).isEqualTo(EventRouter.Effect.RECHECK);
        String reaction = confirmed("react");
        String reply = confirmed("reply");
        String resolution = confirmed("resolve");
        String edit = confirmed("edit");
        when(rows.receiptsOn(1, List.of("7"))).thenReturn(List.of(comment, reaction, reply, resolution, edit));
        assertThat(actions.comments(1, List.of(7L))).containsExactly("comment", "reply");
        assertThat(actions.comments(1, List.of(8L))).isEmpty();
        assertThat(actions.comments(2, List.of(7L))).isEmpty();
        when(connections.hold(OWNER)).thenReturn(false);
        assertThat(send(source("reply", false), false)).isInstanceOf(ActionResult.Abandoned.class);
        assertThat(send(source("react", true), false)).isInstanceOf(ActionResult.Defer.class);
        answering = false;
        when(connections.hold(OWNER)).thenReturn(true);
        when(egress.deliveryAllowed("remove")).thenReturn(true);
        assertThat(send(source("react", true), false)).isInstanceOf(ActionResult.Done.class);
        assertThat(remote).doesNotContainKey("react");
        readable = false;
        assertThatThrownBy(() -> links.resolve(url)).isInstanceOf(SecurityException.class);
        assertThat(new PartReads<>(provider.integration(), this, "read", mock()).resolve(url))
                .isEmpty();
        assertThat(send(source("comment", false), false)).isInstanceOf(ActionResult.Abandoned.class);
        assertThat(writes).isEqualTo(6);
        provider.stored().clear();
        assertThat(send(source("comment", false), false)).isInstanceOf(ActionResult.Cancelled.class);
        assertThat(events).containsExactly(new IntegrationActions.Changed(source("comment", false), Optional.empty()));
    }

    @Test
    void retriesAnUnavailableReadButNeverSendsAfterWithdrawal() {
        open();
        var comment = source("comment", false);
        cannotRead = true;
        assertThatThrownBy(() -> send(comment, false)).hasMessage("Receipt store unavailable");
        assertThat(writes).isZero();
        cannotRead = false;
        readable = false;
        assertThat(send(comment, false)).isInstanceOf(ActionResult.Abandoned.class);
        assertThat(writes).isZero();
        readable = true;
        assertThat(send(comment, false)).isInstanceOf(ActionResult.Done.class);
        assertThat(writes).isOne();
        assertThat(CHECKED.isBound()).isFalse();
    }

    @Test
    void shouldNeverRepeatAnUnconfirmedWrite() {
        open();
        loseAnswer = true;
        var source = source("comment", false);
        assertThatThrownBy(() -> send(source, false)).hasMessage("Response lost");
        assertThat(send(source, true)).isInstanceOf(ActionResult.Done.class);
        assertThat(check(source, 1)).isInstanceOf(CheckResult.Found.class);
        remote.clear();
        assertThat(send(source, true)).isInstanceOf(ActionResult.Uncertain.class);
        assertThat(check(source, 1)).isInstanceOf(CheckResult.Unprovable.class);
        assertThatThrownBy(() -> check(source, 2)).isInstanceOf(SecurityException.class);
        assertThat(writes).isOne();
    }

    private CheckResult check(Source source, long workspace) {
        var target = new Message("7", Optional.empty(), "comment", COMMENT, "text");
        return actions.check(new ActionCheck(
                UUID.randomUUID(),
                workspace,
                actions.kind(),
                source.id(false),
                "delivery",
                mapper.valueToTree(new IntegrationOutbox.Payload(source, mapper.valueToTree(target), false, 0L)),
                null,
                null,
                AT,
                true));
    }

    @Test
    void shouldCountAnUncertainEndByToolAndKindOfAction() {
        for (boolean undo : List.of(false, true)) {
            var id = UUID.randomUUID();
            var source = source("comment", undo);
            when(rows.integrationDecision(1, id)).thenReturn(Optional.of(mapper.writeValueAsString(source)));
            for (var state : List.of(ActionState.CANCELLED, ActionState.UNCERTAIN))
                actions.ended(new ActionEnded(
                        id,
                        1L,
                        actions.kind(),
                        source.id(undo),
                        undo ? Wanted.GONE : Wanted.PRESENT,
                        state,
                        ActionStopReason.WRITE_UNCONFIRMED,
                        null,
                        null,
                        false));
            assertThat(meters.get(CoreMetrics.ACTION_INTEGRATION_UNCERTAIN)
                            .tags(
                                    "integration",
                                    OWNER.integration(),
                                    "operation",
                                    "COMMENT",
                                    "removal",
                                    Boolean.toString(undo))
                            .counter()
                            .count())
                    .isOne();
        }
    }

    /** The tool can have lost only its answer, and a removal of what is gone changes nothing. */
    @Test
    void shouldRepeatAnUnconfirmedRemovalUntilTheToolAnswers() {
        open();
        confirmed("comment");
        when(egress.deliveryAllowed("remove")).thenReturn(true);
        var removal = source("comment", true);
        loseAnswer = true;
        assertThatThrownBy(() -> send(removal, false)).hasMessage("Response lost");
        assertThat(remote).doesNotContainKey("comment");
        assertThatThrownBy(() -> send(removal, true)).hasMessage("Response lost");
        loseAnswer = false;
        assertThat(send(removal, true)).isInstanceOf(ActionResult.Done.class);
        assertThat(writes).as("one comment and three removals").isEqualTo(4);
    }

    @Test
    void startsOnlyWithOneGrantAndChecksItAgainAtTheSend() {
        open();
        var id = UUID.randomUUID();
        actions.startMessage(1, 4, id, "feedback", AT);
        when(permission.recipient(1, 4))
                .thenReturn(Optional.of(new DirectMessagePermission.Recipient(OWNER, "author")));
        actions.startMessage(1, 4, id, "feedback", AT);
        verifyNoInteractions(queue);
        when(permission.allows(OWNER, 4, "author")).thenReturn(true);
        actions.startMessage(1, 4, id, "feedback", AT);
        actions.startMessage(1, 4, id, "feedback", AT);
        var requests = ArgumentCaptor.forClass(ActionRequest.class);
        verify(queue, times(2)).enqueue(requests.capture());
        var first = requests.getAllValues().getFirst();
        assertThat(first.idempotencyKey())
                .isEqualTo(requests.getAllValues().getLast().idempotencyKey());
        assertThat(first.subjectAccountId()).isEqualTo(4L);
        assertThat(Objects.requireNonNull(first.nativeRecipient()).subject()).isEqualTo("author");
        var raw = first.payload();
        var source = mapper.treeToValue(raw.required("source"), Source.class);
        assertThat(source.targetAccount()).isEqualTo(4L);
        assertThat(source.item()).isNull();
        assertThat(source.decision()).isEqualTo(id.toString());
        when(personal.hold(source)).thenReturn(true);
        when(permission.allows(OWNER, 4, "author")).thenReturn(false);
        var attempt = new ActionAttempt(
                UUID.randomUUID(),
                1L,
                actions.kind(),
                first.idempotencyKey(),
                first.deliveryKey(),
                raw,
                1,
                1,
                false,
                false,
                null,
                proof -> actions.sourceIsCurrent(1L, raw, false) && proof.getAsBoolean(),
                first.nativeRecipient());
        assertThat(actions.execute(attempt)).isInstanceOf(ActionResult.Abandoned.class);
        assertThat(writes).isZero();
        when(permission.allows(OWNER, 4, "author")).thenReturn(true);
        when(personal.hold(source)).thenReturn(false);
        assertThat(actions.execute(attempt)).isInstanceOf(ActionResult.Abandoned.class);
        assertThat(writes).isZero();
        when(personal.hold(source)).thenReturn(true);
        var done = (ActionResult.Done) actions.execute(attempt);
        assertThat(done.readbackRef()).contains("reply-id", "channel").doesNotContain("feedback", "\"author\"");
        assertThat(writes).isOne();
    }

    @Test
    void shouldAdmitBothHalvesOfTheAcknowledgementInOrder() {
        var expires = AT.plusSeconds(60);
        var source = source("react", false);
        actions.acknowledge(
                source,
                new ActionInput.React(new ActionInput.Address("7", Optional.empty()), COMMENT, "👀"),
                4L,
                null,
                expires);
        var requests = ArgumentCaptor.forClass(ActionRequest.class);
        verify(queue, times(2)).enqueue(requests.capture());
        var first = requests.getAllValues().getFirst();
        var last = requests.getAllValues().getLast();
        assertThat(first.laneKey()).isEqualTo(last.laneKey());
        assertThat(first.idempotencyKey()).isNotEqualTo(last.idempotencyKey());
        assertThat(first.wanted()).isEqualTo(Wanted.PRESENT);
        assertThat(first.expiresAt()).isEqualTo(expires);
        assertThat(last.wanted()).isEqualTo(Wanted.GONE);
        assertThat(last.expiresAt()).isNull();
    }

    /** The author of the work and the erasure of a person know only the work and the id of the comment in the tool. */
    @Test
    void shouldTakeBackACommentByItsPlaceUntilTheToolConfirmsIt() {
        open();
        String comment = confirmed("comment");
        String resolution = confirmed("resolve");
        when(rows.receiptsOn(1, List.of("7"))).thenReturn(List.of(resolution, comment));
        String place = receiptOf(comment);
        var written = source("comment", false);
        String first = written.id(true);
        assertThat(actions.removable(1, "7")).containsExactly(place);

        assertThat(actions.takeBack(1, "7", place, "removal:1", AT)).isEqualTo(IntegrationActions.TakeBack.QUEUED);

        var earlier = mock(LaneAction.class);
        when(queue.byKeys(1, List.of(first))).thenReturn(Map.of(first, earlier));
        when(earlier.state()).thenReturn(ActionState.FAILED, ActionState.DONE);
        assertThat(actions.takeBack(1, "7", place, "removal:2", AT)).isEqualTo(IntegrationActions.TakeBack.QUEUED);
        assertThat(actions.takeBack(1, "7", place, "removal:3", AT)).isEqualTo(IntegrationActions.TakeBack.GONE);
        assertThat(actions.takeBack(1, "7", receiptOf(resolution), "removal:4", AT))
                .as("the tool has no undo for it")
                .isEqualTo(IntegrationActions.TakeBack.IMPOSSIBLE);
        assertThat(actions.takeBack(1, "7", "unknown", "removal:5", AT))
                .isEqualTo(IntegrationActions.TakeBack.IMPOSSIBLE);

        var removals = ArgumentCaptor.forClass(ActionRequest.class);
        verify(queue, times(2)).enqueue(removals.capture());
        assertThat(removals.getAllValues())
                .extracting(ActionRequest::idempotencyKey)
                .containsExactly(first, first + ".2");
        assertThat(removals.getAllValues()).allSatisfy(removal -> {
            assertThat(removal.wanted()).isEqualTo(Wanted.GONE);
            assertThat(removal.laneKey()).isEqualTo(written.id(false));
        });
    }

    private String receiptOf(String confirmed) {
        return mapper.readValue(confirmed, IntegrationOutbox.Receipt.class)
                .parts()
                .getFirst()
                .location()
                .object();
    }

    @Test
    void rejectsAnotherOperationAndRemovalOfAnotherMessage() {
        var source = source("comment", false);
        var address = new ActionInput.Address(source.requireItem(), source.thread());
        assertThatThrownBy(() -> actions.enqueue(source, new ActionInput.React(address, COMMENT, "👀"), 4L, null, AT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() ->
                        actions.enqueue(source.withdrawal(), new ActionInput.Remove(address, "other"), 4L, null, AT))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void shouldOfferOnlyEnabledDeclaredActionsOfThisConnection() {
        assertThat(actions.available(client()))
                .contains(new IntegrationActions.Offered(
                        "comment", Integration.Operation.COMMENT, "Comment on one paragraph.", true));
        assertThat(actions.reaction(OWNER)).isPresent();
        shared = new SendPermission.Answer(SendPermission.Off.CONNECTION, 1);
        assertThat(actions.available(client()))
                .as("it can still correct what it wrote")
                .extracting(IntegrationActions.Offered::operation)
                .containsOnly(Integration.Operation.EDIT);
        assertThat(actions.reaction(OWNER)).isEmpty();
    }

    @Test
    void shouldExplainAMissingAccessRule() {
        var integration = provider.integration();
        var constructor = Integration.class.getConstructors()[0];
        assertThatThrownBy(() -> constructor.newInstance(
                        integration.connect(),
                        integration.read(),
                        integration.sync(),
                        null,
                        integration.listen(),
                        integration.actions()))
                .hasRootCauseMessage("An integration must supply its access rule");
    }

    @Test
    void shouldExplainAnUndeclaredAction() {
        assertThatThrownBy(() -> send(source("publish", false), false))
                .hasMessage("The integration did not declare action publish");
    }

    @Test
    void shouldNotSendWhatWasDecidedBeforeASwitchWentOffAlsoWhenItIsOnAgain() {
        open();
        var comment = decided(source("comment", false));
        assertThat(actions.switchedOff(1L, comment, false)).isNull();

        shared = new SendPermission.Answer(SendPermission.Off.WORKSPACE, 1);
        assertThat(actions.switchedOff(1L, comment, false)).isEqualTo(ActionStopReason.OFF_FOR_WORKSPACE);
        var whileOff = decided(source("comment", false));

        shared = new SendPermission.Answer(null, 1);
        assertThat(actions.switchedOff(1L, comment, false)).isEqualTo(ActionStopReason.OFF_MEANWHILE);
        assertThat(actions.switchedOff(1L, whileOff, false)).isEqualTo(ActionStopReason.OFF_MEANWHILE);
        assertThat(actions.switchedOff(1L, decided(source("comment", false)), false))
                .as("a decision from after the change")
                .isNull();
    }

    @Test
    void shouldCorrectAndRemoveWhatHephaestusWroteWhileEverySwitchIsOff() {
        open();
        shared = new SendPermission.Answer(SendPermission.Off.ORGANIZATION, 1);
        reviews = new SendPermission.Answer(SendPermission.Off.REVIEWS, 1);
        assertThat(actions.switchedOff(1L, decided(source("comment", false)), false))
                .as("the first level that is off gives the reason")
                .isEqualTo(ActionStopReason.OFF_FOR_ORGANIZATION);
        for (var own : List.of(source("edit", false), source("comment", true)))
            assertThat(actions.switchedOff(1L, decided(own), false)).isNull();

        shared = SendPermission.Answer.FREE;
        assertThat(actions.switchedOff(1L, decided(source("comment", false)), false))
                .as("the message carries a Finding of a Review")
                .isEqualTo(ActionStopReason.REVIEWS_OFF);
    }

    /** What the outbox stores when it decides the action now. */
    private JsonNode decided(Source source) {
        clearInvocations(queue);
        var address = new ActionInput.Address(source.requireItem(), source.thread());
        var input = source.undo()
                ? new ActionInput.Remove(address, source.key())
                : switch (source.action()) {
                    case "edit" -> new ActionInput.Edit(address, "comment", COMMENT, "text");
                    default -> new ActionInput.Comment(address, Optional.empty(), "text");
                };
        actions.enqueue(source, input, 4L, null, AT);
        var request = ArgumentCaptor.forClass(ActionRequest.class);
        verify(queue).enqueue(request.capture());
        return request.getValue().payload();
    }
}

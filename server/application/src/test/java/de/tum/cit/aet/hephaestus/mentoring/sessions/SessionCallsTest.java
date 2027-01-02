package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Told;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.context.evidence.WorkTools;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.mentoring.conversations.LearningAddress;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.OnWork;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.TogetherCalls;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.profile.preferences.FeedbackPreferenceOnItem;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class SessionCallsTest {
    private static final Binding WORK = new Binding(11, "session:shared:5", 0, 1, "OPERATIONAL");

    private final JsonMapper json = new JsonMapper();
    private final TogetherCalls together = mock(TogetherCalls.class);
    private final Members members = mock(Members.class);
    private final Workspaces workspaces = mock(Workspaces.class);
    private final SessionModel models = mock(SessionModel.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final AnotherLook looks = mock(AnotherLook.class);
    private final WorkTools tools = mock(WorkTools.class);
    private final WorkReads reads = mock(WorkReads.class);
    private final SessionProfile profile = mock(SessionProfile.class);
    private final SessionCalls calls = new SessionCalls(
            new TransactionTemplate(mock(PlatformTransactionManager.class)),
            models,
            together,
            mock(LearningEntries.class),
            mock(LearningAddress.class),
            mock(OwnerScope.class),
            workspaces,
            new SessionTurns(meters),
            tools,
            reads,
            profile);
    private final PersonalCallbacks personal = new PersonalCallbacks(
            mock(),
            members,
            Clock.systemUTC(),
            new TransactionTemplate(mock(PlatformTransactionManager.class)),
            models,
            calls,
            profile,
            mock(),
            mock(),
            mock(),
            mock());
    private final WorkCallbacks work = new WorkCallbacks(
            members,
            mock(WorkspaceLocks.class),
            Clock.systemUTC(),
            models,
            calls,
            looks,
            mock(OpenQuestions.class),
            mock(BoardFeedbackDesk.class),
            mock(OnWork.class),
            mock(),
            mock(),
            mock(),
            new TransactionTemplate(mock(PlatformTransactionManager.class)),
            mock(),
            mock());

    @Test
    void shouldBindReadsToOneTurnOfTheSharedItemAndRecheckAccess() {
        var go = new ServingAnswer.Go(Set.of(DataHandlingTier.IN_HOUSE));
        var body = json.createObjectNode().put("turn", UUID.randomUUID().toString());
        var input = body.putObject("input").put("item", "item:87");
        var answer = json.createObjectNode().put("state", "opened");
        when(tools.shared(eq(11L), eq(5L), any(), any(), eq(input))).thenReturn(answer);
        when(members.mayServeHeld(any())).thenReturn(go, go, go, go, go).thenThrow(new SecurityException());
        assertThat(work.invoke(WORK, "open", body)).isEqualTo(answer);
        assertThat(work.invoke(WORK, "follow", body)).isEqualTo(answer);
        body.put("turn", UUID.randomUUID().toString());
        assertThatThrownBy(() -> work.invoke(WORK, "open", body)).isInstanceOf(SecurityException.class);
        var causes = ArgumentCaptor.forClass(UUID.class);
        verify(tools, times(3)).shared(eq(11L), eq(5L), causes.capture(), any(), eq(input));
        var ids = causes.getAllValues();
        assertThat(ids.getFirst()).isEqualTo(ids.get(1)).isNotEqualTo(ids.getLast());
    }

    /** A channel has no item of its own, and its session can have read the work of several. */
    @Test
    void shouldSayWhichToldMessagesAreGoneWithoutTheirWords() {
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(Set.of(DataHandlingTier.IN_HOUSE)));
        var start = new Told("5", "m1", "digest", 240);
        var whole = new Told("6", "m2", "other", null);
        when(tools.compare(11, 0, List.of(start, whole)))
                .thenReturn(new WorkTools.Comparison(
                        List.of(start),
                        Set.of("5"),
                        Set.of("7"),
                        Map.of("6", Optional.of(Instant.parse("2026-04-04T12:00:00Z")))));
        var channel = new Binding(11, "session:shared:11/3/T1/C1", 0, 1, "OPERATIONAL");
        var body = json.readTree("""
                {"told":[{"item":"5","id":"m1","words":"digest","size":240},{"item":"6","id":"m2","words":"other"}]}
                """);
        assertThat(work.invoke(channel, "told", body)).isEqualTo(json.readTree("""
                {"gone":[{"item":"5","id":"m1","words":"digest","size":240}],
                 "compared":["5"],"unread":["7"],"away":[{"item":"6","until":"2026-04-04T12:00:00Z"}]}
                """));
        assertThatThrownBy(() -> work.invoke(
                        channel, "told", json.readTree("{\"told\":[{\"item\":\"x\",\"id\":\"m\",\"words\":\"\"}]}")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> work.invoke(
                        channel, "told", json.readTree("{\"told\":[{\"item\":\"5\",\"id\":\" \",\"words\":\"\"}]}")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseABlankField() {
        var body = json.createObjectNode().put("turn", UUID.randomUUID().toString());
        assertThatThrownBy(() -> work.invoke(WORK, "ended", body.put("end", " ")))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(reads);
    }

    @ParameterizedTest
    @CsvSource({"ended,stopped", "ended,decided", "decided,decided"})
    void shouldEndOnlyTheTraceOfThisTurn(String op, String end) {
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(Set.of(DataHandlingTier.IN_HOUSE)));
        var body = json.createObjectNode().put("turn", UUID.randomUUID().toString());
        var input = body.putObject("input").put("item", "item:5");
        when(tools.shared(eq(11L), eq(5L), any(), eq("open"), eq(input))).thenReturn(json.createObjectNode());
        work.invoke(WORK, "open", body);
        var cause = ArgumentCaptor.forClass(UUID.class);
        verify(tools).shared(eq(11L), eq(5L), cause.capture(), eq("open"), eq(input));
        if (op.equals("ended")) body.put("end", end);
        else body.put("id", UUID.randomUUID().toString()).put("outcome", "answered");
        work.invoke(WORK, op, body);
        verify(reads).endTrace(11L, cause.getValue());
        if (end.equals("stopped"))
            assertThat(meters.get("mentoring.events").counters()).allMatch(counter -> counter.count() == 0);
    }

    private ObjectNode call(String op) {
        return (ObjectNode) json.readTree("""
                {"op":"%s","key":"one","request":{"session":"shared:5"}}
                """.formatted(op));
    }

    @Test
    void shouldActAsTheSessionThatTheDoorChecked() {
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(Set.of(DataHandlingTier.IN_HOUSE)));
        var answer = json.createObjectNode().put("ok", true);
        when(together.call(eq(11L), eq("shared:5"), eq("inbox"), eq("one"), any(), isNull()))
                .thenReturn(answer);
        assertThat(work.invoke(WORK, "together", call("inbox"))).isEqualTo(answer);
        when(together.opens(eq(11L), eq("shared:5"), any(), any())).thenReturn(List.of(true, false));
        assertThat(work.invoke(WORK, "opens", json.readTree("""
                        {"circle":{"item":"5"},"of":[{"item":"5"},{"people":["7"]}]}
                        """))
                        .required("open")
                        .toString())
                .isEqualTo("[true,false]");
        assertThatThrownBy(() -> work.invoke(WORK, "profile", json.createObjectNode()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("unsupported");
    }

    @Test
    void shouldRefuseACallOfThePersonalSessionOfAPersonWhoLeft() {
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Ended(ServingAnswer.EndReason.NOT_A_MEMBER));
        var person = new Binding(11, PersonalSessionOperations.address(11, 7), 7, 1, "PERSONAL");

        assertThatThrownBy(() -> personal.invoke(person, "together", call("take")))
                .isInstanceOf(SecurityException.class);

        var asked = ArgumentCaptor.forClass(Members.Work.class);
        verify(members).mayServeHeld(asked.capture());
        assertThat(asked.getValue().audience()).isEqualTo(new Members.People(Set.of(7L)));
        verifyNoInteractions(together);
    }

    @Test
    void shouldNameTheOperationsThatASessionCanAskFor() {
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(Set.of(DataHandlingTier.IN_HOUSE)));
        when(models.find(eq(11L), any(), any(), any())).thenReturn(Optional.of(mock(ModelRoute.class)));
        when(models.describe(any())).thenReturn(json.createObjectNode().put("id", "instance:3"));
        when(together.operations()).thenReturn(Set.of("look"));
        assertThat(work.invoke(WORK, "model", json.createObjectNode()))
                .isEqualTo(json.readTree("{\"id\":\"instance:3\",\"operations\":[\"look\"]}"));
    }

    /** Without a model the session cannot write a new text, and a repeated call still gets its first answer. */
    @Test
    void shouldNameTheModelOfTheSessionForATextOnly() {
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(Set.of(DataHandlingTier.IN_HOUSE)));
        when(together.call(eq(11L), eq("shared:5"), any(), eq("one"), any(), any()))
                .thenReturn(json.createObjectNode());

        work.invoke(WORK, "together", call("say"));
        var route = mock(ModelRoute.class);
        when(models.find(eq(11L), any(), any(), any())).thenReturn(Optional.of(route));
        when(models.name(route)).thenReturn(Optional.of("writer-1"));
        work.invoke(WORK, "together", call("say"));
        work.invoke(WORK, "together", call("inbox"));

        verify(together).call(eq(11L), eq("shared:5"), eq("say"), eq("one"), any(), isNull());
        verify(together).call(eq(11L), eq("shared:5"), eq("say"), eq("one"), any(), eq("writer-1"));
        verify(together).call(eq(11L), eq("shared:5"), eq("inbox"), eq("one"), any(), isNull());
    }

    @Test
    void shouldAddFeedbackPreferencesOnlyToTheItemOfTheSessionAndForItsModelNow() {
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(Set.of(DataHandlingTier.IN_HOUSE)));
        var picture = json.createObjectNode();
        picture.putObject("item");
        var words = Map.of(7L, List.of(new FeedbackPreferenceOnItem(null, "Short")));
        when(profile.preferencesOn(11, 5)).thenReturn(words);
        when(together.call(eq(11L), eq("shared:5"), eq("look"), any(), any(), isNull()))
                .thenReturn(picture);
        var own = call("look");
        own.withObject("request").putObject("matter").put("kind", "item").put("id", "5");
        work.invoke(WORK, "together", own);
        verify(profile, never()).addPreferences(anyLong(), any(), any(), any());

        var route = mock(ModelRoute.class);
        when(route.tier()).thenReturn(DataHandlingTier.IN_HOUSE);
        when(models.find(eq(11L), any(), any(), any())).thenReturn(Optional.of(route));
        var other = call("look");
        other.withObject("request").putObject("matter").put("kind", "item").put("id", "6");
        work.invoke(WORK, "together", other);
        verify(profile, never()).addPreferences(anyLong(), any(), any(), any());

        work.invoke(WORK, "together", own);
        verify(profile).addPreferences(11, words, DataHandlingTier.IN_HOUSE, picture);
        verify(profile, never()).preferencesOn(11, 6);

        // The access ends while the preferences are read.
        when(members.mayServeHeld(any()))
                .thenReturn(
                        new ServingAnswer.Go(Set.of(DataHandlingTier.IN_HOUSE)),
                        new ServingAnswer.Ended(ServingAnswer.EndReason.WORKSPACE_GONE));
        assertThatThrownBy(() -> work.invoke(WORK, "together", own)).isInstanceOf(SecurityException.class);
    }

    @ParameterizedTest
    @CsvSource({"decided,SHARED_TURN_DECIDED", "failed,SHARED_TURN_FAILED", "limited,SHARED_TURN_LIMITED"})
    void shouldCountTheEndOfATurnAlsoForASessionThatMayNotGoOn(String end, String kind) {
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Ended(ServingAnswer.EndReason.SWITCHED_OFF));

        work.invoke(
                WORK,
                "ended",
                json.createObjectNode()
                        .put("turn", UUID.randomUUID().toString())
                        .put("end", end));

        assertThat(meters.get("mentoring.events").tag("kind", kind).counter().count())
                .isEqualTo(1);
        assertThat(meters.get("mentoring.events").counters().stream()
                        .mapToDouble(counter -> counter.count())
                        .sum())
                .isEqualTo(1);
    }

    @Test
    void shouldTellThePlanWhyNothingWasDecidedOnlyWhenTheSessionDoesNotTryAgain() {
        work.invoke(
                WORK,
                "ended",
                json.createObjectNode()
                        .put("turn", UUID.randomUUID().toString())
                        .put("end", "failed"));
        verify(together, never()).unfinished(anyLong(), any(), any(), any());

        work.invoke(WORK, "ended", json.readTree("""
                {"turn":"01934765-da1a-7e6c-8539-cb093cabb4f3","end":"limited","unfinished":{"reason":"The turn took too long.","items":["5"]}}
                """));
        verify(together).unfinished(11, "shared:5", "The turn took too long.", List.of("5"));
    }

    @Test
    void shouldGiveNothingToASessionThatMayNotGoOn() {
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Ended(ServingAnswer.EndReason.SWITCHED_OFF));
        assertThatThrownBy(() -> work.invoke(WORK, "together", call("inbox"))).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> work.invoke(WORK, "learning", json.createObjectNode()))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> work.invoke(WORK, "model", json.createObjectNode()))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> work.invoke(WORK, "review", json.readTree("""
                        {"key":"k","item":"5","question":"Is it?","cause":{"source":"event","id":"e"}}
                        """)))
                .isInstanceOf(SecurityException.class);
        verify(looks, never()).request(any(), any());
        assertThatThrownBy(() -> work.pay(WORK, "reserve", route -> json.createObjectNode()))
                .isInstanceOf(SecurityException.class);
        verify(together, never()).call(anyLong(), any(), any(), any(), any(), any());
        verify(models, never()).route(anyLong(), any(), any(), any());
        verify(models, never()).find(anyLong(), any(), any(), any());
    }

    @Test
    void shouldAskForAnotherLookAtItsOwnItemOnly() {
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(Set.of(DataHandlingTier.IN_HOUSE)));
        var look = (ObjectNode) json.readTree("""
                {"key":"k","item":"5","question":"Is the retry safe?",
                "cause":{"source":"person","id":"7","at":"2026-12-30T12:00:00Z","root":"message-1"}}
                """);
        when(looks.request(
                        eq(new AnotherLook.Look(11, 5, "shared:5", "k", null, "Is the retry safe?", "message-1")),
                        any()))
                .thenReturn(new AnotherLook.Answer.Refused("No workflow reviews this item now."));
        assertThat(work.invoke(WORK, "review", look))
                .isEqualTo(json.readTree("{\"refused\":\"No workflow reviews this item now.\"}"));

        var foreign = look.deepCopy().put("item", "6");
        assertThatThrownBy(() -> work.invoke(WORK, "review", foreign)).isInstanceOf(SecurityException.class);
        // The id of a person never becomes the root of a review.
        look.withObject("cause").remove("root");
        assertThatThrownBy(() -> work.invoke(WORK, "review", look)).isInstanceOf(IllegalArgumentException.class);
        verify(looks).request(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"read", "spoken", "removed"})
    void shouldTakeAnEndThatIsOwedAlsoWhenTheSessionMayNotGoOn(String end) {
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Ended(ServingAnswer.EndReason.SWITCHED_OFF));
        when(together.call(eq(11L), eq("shared:5"), eq(end), eq("one"), any(), isNull()))
                .thenReturn(json.createObjectNode());
        assertThat(work.invoke(WORK, "together", call(end)).isObject()).isTrue();
    }
}

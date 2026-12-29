package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.slack.api.model.block.ActionsBlock;
import com.slack.api.model.block.ContextBlock;
import com.slack.api.model.block.LayoutBlock;
import com.slack.api.model.block.MarkdownBlock;
import com.slack.api.model.block.SectionBlock;
import com.slack.api.model.block.composition.MarkdownTextObject;
import com.slack.api.model.block.composition.PlainTextObject;
import com.slack.api.model.block.element.ButtonElement;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionEnded;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.ActionVariants;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.SlackRefusal;
import de.tum.cit.aet.hephaestus.delivery.action.Wanted;
import de.tum.cit.aet.hephaestus.mentor.slack.SlackHephaestusUiLinks;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectIntent;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectKind;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectRef;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEffectProof;
import de.tum.cit.aet.hephaestus.mentor.spi.ObservationTarget;
import de.tum.cit.aet.hephaestus.mentor.spi.Proof;
import de.tum.cit.aet.hephaestus.mentor.spi.ProofRefusal;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderObservation;
import de.tum.cit.aet.hephaestus.mentor.spi.RenderProjection;
import de.tum.cit.aet.hephaestus.mentor.spi.RequestRef;
import de.tum.cit.aet.hephaestus.mentor.spi.RestoreReadback;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractReason;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.ModelLinkHosts;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.json.JsonMapper;

class MentorSlackEffectAdapterTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-11-27T01:00:00Z");
    private static final Route ROUTE = new Route(
            Transport.SLACK, "T1", "D1", null, SlackTs.ofInstant(NOW.minus(Duration.ofDays(2))), 7L, 42L, 9L, "U1");
    private static final EffectRef REF = new EffectRef(UUID.randomUUID());
    private static final String KEY = "notice:9:42";
    private static final Proof.Allowed ALLOWED = new Proof.Allowed(
            new EffectIntent(
                    REF,
                    KEY,
                    EffectKind.RETENTION_NOTICE,
                    null,
                    new Audience(Transport.SLACK, 42L, "D1", null),
                    ROUTE,
                    new ScopeStamp(9L, 0L, 5L, 0L, new AuthorityScope.Slack(7L, 42L, 0L, "U1")),
                    null,
                    NOW.plusSeconds(120)),
            new RenderProjection.FixedText(EffectKind.RETENTION_NOTICE));
    private static final ProviderObservation OBSERVED =
            new ProviderObservation(REF, ROUTE.fingerprint(), "U1", Set.of("U1"), 5L, NOW);
    private static final UUID REQUEST = UUID.randomUUID();
    private static final UUID ANSWER = UUID.randomUUID();
    private static final String OPEN_URL = "https://app.example.test/w/ase/conversation";
    private static final String ORIGINAL_KEY = "original-key";
    private static final String RECENT = SlackTs.ofInstant(NOW.minus(Duration.ofHours(23)));
    private static final String OLD = SlackTs.ofInstant(NOW.minus(Duration.ofHours(25)));
    /** Old enough that Slack may only hide it. */
    private static final String HIDDEN = SlackTs.ofInstant(NOW.minus(Duration.ofDays(100)));

    private static final ProviderObservation NO_READERS =
            new ProviderObservation(REF, ROUTE.fingerprint(), "U1", Set.of(), 5L, NOW);
    private final JsonMapper mapper = JsonMapper.builder().build();
    /** The kind of the claimed effect, as the runtime reports it before any provider read. */
    private EffectKind claimed = EffectKind.RETENTION_NOTICE;

    private Instant now = NOW;

    @Mock
    private ObjectProvider<SlackMessageService> messages;

    @Mock
    private ObjectProvider<SlackHephaestusUiLinks> links;

    @Mock
    private ObjectProvider<MentorEffectProof> proof;

    @Mock
    private SlackMessageService slack;

    @Mock
    private SlackMessageService.BoundRoute bound;

    @Mock
    private SlackHephaestusUiLinks app;

    @Mock
    private MentorEffectProof runtime;

    @Mock
    private PlatformTransactionManager transactions;

    @Mock
    private ModelLinkHosts linkHosts;

    @Mock
    private Workspaces workspaces;

    @Captor
    private ArgumentCaptor<List<LayoutBlock>> blocks;

    @Test
    void shouldPostFixedCopyAndTheExactBindingSettingsLinkAfterTheSecondProof() {
        var adapter = ready();
        when(runtime.check(REF, OBSERVED)).thenReturn(ALLOWED);
        readyToPost();
        when(bound.post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any()))
                .thenAnswer(call -> {
                    var blocks = call.<List<?>>getArgument(0);
                    assertThat(blocks).hasSize(2);
                    assertThat(blocks.getFirst())
                            .isInstanceOfSatisfying(
                                    MarkdownBlock.class,
                                    block -> assertThat(block.getText())
                                            .isEqualTo(
                                                    "Slack may retain and export this DM, including Hephaestus replies."));
                    assertThat(blocks.getLast())
                            .isInstanceOfSatisfying(
                                    SectionBlock.class,
                                    block -> assertThat(block.getText())
                                            .isInstanceOfSatisfying(
                                                    MarkdownTextObject.class,
                                                    link -> assertThat(link.getText())
                                                            .isEqualTo(
                                                                    "<https://app.example.test/settings#slack-dm-binding-42|Use my personal context in Slack DMs>")));
                    assertThat(call.<BooleanSupplier>getArgument(3).getAsBoolean())
                            .isTrue();
                    return new SlackMessageService.Posted("D1", "101.000001");
                });

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Done("101.000001"));
        verify(runtime, times(2)).check(REF, OBSERVED);
    }

    @Test
    void shouldCarryTheWireProofRefusalOutOfTheSlackCallback() {
        var adapter = ready();
        when(runtime.check(REF, OBSERVED)).thenReturn(ALLOWED, new Proof.Refused(ProofRefusal.AUTHORIZATION_CHANGED));
        readyToPost();
        when(bound.post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any()))
                .thenAnswer(call -> {
                    assertThat(call.<BooleanSupplier>getArgument(3).getAsBoolean())
                            .isFalse();
                    throw new SlackSendException(7L, "D1", "not_admitted");
                });

        assertThat(adapter.execute(attempt(false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN, ProofRefusal.AUTHORIZATION_CHANGED));
    }

    @Test
    void shouldRecoverTheNoticeByItsDeliveryKeyEvenWithoutARestoredWriteMarker() {
        var adapter = ready();
        when(runtime.check(REF, OBSERVED)).thenReturn(ALLOWED);
        when(bound.readPost(KEY, 3)).thenReturn(new SlackMessageService.Matches(List.of("101.000001"), false));

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Done("101.000001"));
        verify(bound, never()).post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLeaveIncompleteReadbackUnconfirmed(boolean possibleReceipt) {
        var adapter = ready();
        when(runtime.check(REF, OBSERVED)).thenReturn(ALLOWED);
        var receipts = possibleReceipt ? List.of("101.000001") : List.<String>of();
        when(bound.readPost(KEY, 3)).thenReturn(new SlackMessageService.Matches(receipts, true));

        assertThat(adapter.execute(attempt(true)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
        verify(bound, never()).post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any());
    }

    /** Only an HTTP 429 names a wait. Slack also refuses for a time in the body of an HTTP 200 answer. */
    @ParameterizedTest
    @CsvSource({"ratelimited,12345,PT13S", "ratelimited,-1,PT1M", "rate_limited,-1,PT1M", "team_added_to_org,-1,PT1M"})
    void shouldPostAfterTheWaitAndSpendTheAttemptWhenSlackTakesNoPostForNow(
            String code, long retryAfterMillis, Duration wait) {
        var adapter = ready();
        when(runtime.check(REF, OBSERVED)).thenReturn(ALLOWED);
        readyToPost();
        when(bound.post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any()))
                .thenAnswer(call -> {
                    assertThat(call.<BooleanSupplier>getArgument(3).getAsBoolean())
                            .isTrue();
                    throw new SlackSendException(7L, "D1", code, retryAfterMillis);
                })
                .thenAnswer(call -> {
                    assertThat(call.<BooleanSupplier>getArgument(3).getAsBoolean())
                            .isTrue();
                    return new SlackMessageService.Posted("D1", "101.000001");
                });

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Retry(wait));
        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Done("101.000001"));
    }

    @Test
    void shouldRecordTheErrorWhenSlackRefusesThePostForGood() {
        var adapter = ready();
        when(runtime.check(REF, OBSERVED)).thenReturn(ALLOWED);
        readyToPost();
        when(bound.post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any()))
                .thenThrow(new SlackSendException(7L, "D1", "channel_not_found"));

        try (var logs = new LogCapture(SlackRefusal.class)) {
            assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Failed(ActionStopReason.REJECTED));
            assertThat(logs.events("slack.write.refused"))
                    .singleElement()
                    .satisfies(record -> assertThat(record)
                            .containsEntry("action.kind", "MENTOR_EFFECT")
                            .containsEntry("slack.error", "channel_not_found"));
        }
    }

    @Test
    void shouldRefuseTheOriginalRouteWhenTheAuthorizationIsStaleOnRetry() {
        var adapter = ready();
        when(runtime.check(REF, OBSERVED)).thenReturn(new Proof.Refused(ProofRefusal.AUTHORIZATION_CHANGED));

        assertThat(adapter.execute(attempt(false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN, ProofRefusal.AUTHORIZATION_CHANGED));
        verify(slack).bind(ROUTE, ConnectionPurpose.WORK);
        verify(bound, never()).post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any());
    }

    /** Also after an earlier write: the wait keeps its mark. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldSpendNoAttemptWhileALockOfTheProofIsBusy(boolean afterEarlierWrite) {
        var adapter = retracting();
        when(runtime.check(REF, NO_READERS))
                .thenThrow(new CannotAcquireLockException("Workspace lifecycle holds the guard"));

        assertThat(adapter.execute(attempt(afterEarlierWrite)))
                .isEqualTo(new ActionResult.Defer(Duration.ofSeconds(2)));
        verify(messages, never()).getIfAvailable();
    }

    @Test
    void shouldDeferAfterTheWriteProofRollsBackOnAuthorityContention() {
        var adapter = ready();
        when(runtime.check(REF, OBSERVED))
                .thenReturn(ALLOWED)
                .thenThrow(new CannotAcquireLockException("Workspace lifecycle holds the guard"));
        readyToPost();
        when(bound.post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any()))
                .thenAnswer(call -> {
                    assertThat(call.<BooleanSupplier>getArgument(3).getAsBoolean())
                            .isFalse();
                    throw new SlackSendException(7L, "D1", "not_admitted");
                });

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Defer(Duration.ofSeconds(2)));
    }

    @ParameterizedTest
    @CsvSource({
        "RECEIPT, Hephaestus received your message.",
        "TERMINAL_FAILURE, Hephaestus could not finish this reply. Try again."
    })
    void shouldPostTheFixedLineWithoutAWebAddress(EffectKind kind, String line) {
        var adapter = ready();
        allow(effect(kind, new RenderProjection.FixedText(kind)));
        noPostYet();
        delivers();

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Done("101.000001"));
        assertThat(posted(line))
                .singleElement()
                .satisfies(block -> assertThat(markdown(block)).isEqualTo(line));
    }

    @ParameterizedTest
    @CsvSource({
        "ANSWER, ANSWER, true",
        "RECEIPT, RECEIPT, false",
        "CONTINUATION, CONTINUATION, false",
        "TERMINAL_FAILURE, FAILURE, false",
        "RETENTION_NOTICE, NOTIFY, false"
    })
    void shouldTellARestoreWhatEachPostIsAndWhichQuestionItAnswers(
            EffectKind kind, DeliveryKeys.SlackKind wire, boolean covers) {
        var adapter = ready();
        allow(effect(
                kind,
                kind == EffectKind.ANSWER
                        ? RenderProjection.Answer.of(ANSWER, "Add a test for the retry path.", false)
                        : new RenderProjection.FixedText(kind)));
        noPostYet();
        delivers();
        switch (kind) {
            case ANSWER -> names("ASE");
            case CONTINUATION -> webAddress();
            case RETENTION_NOTICE -> {
                when(links.getIfAvailable()).thenReturn(app);
                when(app.userSettingsUrl()).thenReturn("https://app.example.test/settings");
            }
            default -> {}
        }

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Done("101.000001"));
        var delivery = ArgumentCaptor.forClass(DeliveryKeys.SlackPayload.class);
        verify(bound).post(anyList(), anyString(), delivery.capture(), any());
        assertThat(delivery.getValue())
                .isEqualTo(
                        new DeliveryKeys.SlackPayload(wire, KEY, covers ? List.of(ROUTE.sourceTs()) : List.of(), null));
    }

    @Test
    void shouldPostTheAppPointerWithTheButtonThatOpensTheConversation() {
        var adapter = ready();
        allow(effect(EffectKind.CONTINUATION, new RenderProjection.FixedText(EffectKind.CONTINUATION)));
        noPostYet();
        delivers();
        webAddress();

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Done("101.000001"));
        var sent = posted("Continue this in Hephaestus.");
        assertThat(sent).hasSize(2);
        assertThat(markdown(sent.getFirst())).isEqualTo("Continue this in Hephaestus.");
        assertOpensTheRequest(sent.getLast());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldPostTheAnswerWithItsAiLabelAndTheButtonOnlyWhenItContinuesInTheApp(boolean appContinuation) {
        var adapter = ready();
        allow(effect(
                EffectKind.ANSWER,
                RenderProjection.Answer.of(
                        ANSWER, "The retry path has no test: https://evil.example/?q=1", appContinuation)));
        noPostYet();
        delivers();
        names("ASE");
        if (appContinuation) webAddress();

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Done("101.000001"));
        // Notification text holds none of the answer's words.
        var sent = posted("Hephaestus replied.");
        assertThat(sent).hasSize(appContinuation ? 3 : 2);
        assertThat(markdown(sent.getFirst())).isEqualTo("The retry path has no test: `https://evil.example/?q=1`");
        if (appContinuation) assertOpensTheRequest(sent.get(1));
        assertThat(sent.getLast())
                .isInstanceOfSatisfying(
                        ContextBlock.class,
                        label -> assertThat(label.getElements())
                                .singleElement()
                                .isInstanceOfSatisfying(
                                        PlainTextObject.class,
                                        text -> assertThat(text.getText())
                                                .isEqualTo(SlackConversationPosts.aiLabel("ASE"))));
    }

    @ParameterizedTest
    @EnumSource(
            value = EffectKind.class,
            names = {"RETENTION_NOTICE", "CONTINUATION", "ANSWER"})
    void shouldNotPostAnEffectThatNeedsALinkWhenTheInstanceHasNoWebAddress(EffectKind kind) {
        var adapter = ready();
        var render = kind == EffectKind.ANSWER
                ? RenderProjection.Answer.of(ANSWER, "Add a test for the retry path.", true)
                : new RenderProjection.FixedText(kind);
        allow(effect(kind, render));
        noPostYet();
        when(links.getIfAvailable()).thenReturn(app);
        if (kind == EffectKind.RETENTION_NOTICE) when(app.userSettingsUrl()).thenReturn("");
        else {
            when(workspaces.find(7L))
                    .thenReturn(Optional.of(new WorkspaceFacts(7L, "ase", "ASE", false, WorkspaceFacts.State.ACTIVE)));
            when(app.conversationUrl("ase")).thenReturn("");
        }
        if (kind == EffectKind.ANSWER) when(linkHosts.forWorkspace(7L)).thenReturn(Set.of());

        assertThat(adapter.execute(attempt(false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED));
        verify(bound, never()).post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any());
    }

    @Test
    void shouldRefuseAProjectionOfAnotherKindThanTheEffect() {
        var adapter = ready();
        allow(effect(EffectKind.RECEIPT, new RenderProjection.FixedText(EffectKind.TERMINAL_FAILURE)));
        noPostYet();

        assertThat(adapter.execute(attempt(false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN, ProofRefusal.OBSERVATION_MISMATCH));
        verify(bound, never()).post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any());
    }

    @Test
    void shouldWaitForTheOriginalBeforeItRetractsIt() {
        var adapter = retracting();
        when(runtime.check(REF, NO_READERS)).thenReturn(new Proof.Refused(ProofRefusal.HELD));

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Defer(Duration.ofMinutes(1)));
        verify(messages, never()).getIfAvailable();
    }

    @Test
    void shouldKeepAnOldReplyToADeletedQuestionWithoutCallingSlack() {
        var adapter = retracting();
        retraction(RetractReason.QUESTION_DELETED, OLD);

        assertKept(adapter.execute(attempt(false)), "TOO_OLD");
        verify(messages, never()).getIfAvailable();
    }

    @ParameterizedTest
    @CsvSource({"QUESTION_DELETED, false", "ERASURE, false", "ERASURE, true"})
    void shouldDeleteTheReplyAtItsReceipt(RetractReason reason, boolean old) {
        var adapter = connected();
        String ts = old ? OLD : RECENT;
        retraction(reason, ts);
        deletes(ts);

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Done(ts));
        verify(runtime, times(2)).check(REF, NO_READERS);
        verify(bound, never()).observesAskerInDm();
        verify(bound, never()).readPost(anyString(), anyInt());
    }

    /** The reply is not among the pages that a readback gives, or it is so old that Slack may only hide it. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldDeleteForAnErasureAgainAtItsReceiptAfterAStartedDelete(boolean hidden) {
        var adapter = connected();
        String ts = hidden ? HIDDEN : RECENT;
        retraction(RetractReason.ERASURE, ts);
        lenient().when(bound.readPost(ORIGINAL_KEY, 3)).thenReturn(new SlackMessageService.Matches(List.of(), !hidden));
        deletes(ts);

        assertThat(adapter.execute(attempt(true))).isEqualTo(new ActionResult.Done(ts));
    }

    @Test
    void shouldDeleteTheReplyThatReadbackFindsByItsDeliveryKey() {
        var adapter = connected();
        retraction(RetractReason.QUESTION_DELETED, null);
        found(false, RECENT);
        deletes(RECENT);

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Done(RECENT));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldSettleAbsentWhenTheCompleteHistoryHoldsNoReply(boolean writeStarted) {
        var adapter = connected();
        retraction(RetractReason.ERASURE, null);
        found(false);

        assertThat(adapter.execute(attempt(writeStarted)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.ABSENT));
        verify(bound, never()).delete(anyString(), any());
    }

    @Test
    void shouldKeepAnOldReplyThatReadbackFindsForADeletedQuestion() {
        var adapter = connected();
        retraction(RetractReason.QUESTION_DELETED, null);
        found(false, OLD);

        assertKept(adapter.execute(attempt(false)), "TOO_OLD");
        verify(bound, never()).delete(anyString(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"partial", "unreadable", "twice"})
    void shouldLeaveAReplyItCannotPinDownUnconfirmed(String history) {
        var adapter = connected();
        retraction(RetractReason.ERASURE, null);
        switch (history) {
            case "partial" -> found(true);
            case "twice" -> found(false, OLD, RECENT);
            default ->
                when(bound.readPost(ORIGINAL_KEY, 3)).thenThrow(new SlackSendException(7L, "D1", "not_in_channel"));
        }

        assertThat(adapter.execute(attempt(false)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
        verify(bound, never()).delete(anyString(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldSettleAbsentWhenSlackHoldsNoSuchMessage(boolean afterStartedDelete) {
        var adapter = connected();
        retraction(RetractReason.ERASURE, RECENT);
        failsAfterAdmission(new SlackSendException(7L, "D1", "message_not_found"));

        assertThat(adapter.execute(attempt(afterStartedDelete)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.ABSENT));
    }

    /** The last failure is an ended connection, which Slack did not answer. */
    @ParameterizedTest
    @CsvSource({
        "cant_delete_message, CANT_DELETE_MESSAGE, cant_delete_message",
        "a_code_slack_added, OTHER, a_code_slack_added",
        "Not allowed: D1, OTHER, other",
        "no_active_slack_connection, OTHER,"
    })
    void shouldRecordWhySlackRefusedTheDelete(String slackError, String code, @Nullable String recorded) {
        var adapter = connected();
        retraction(RetractReason.ERASURE, RECENT);
        failsAfterAdmission(new SlackSendException(7L, "D1", slackError));

        try (var logs = new LogCapture(SlackRefusal.class)) {
            assertKept(adapter.execute(attempt(false)), code);
            assertThat(logs.events("slack.write.refused"))
                    .extracting(record -> record.get("slack.error"))
                    .isEqualTo(recorded == null ? List.of() : List.of(recorded));
        }
    }

    @ParameterizedTest
    @CsvSource({
        "ratelimited,12345,false,PT13S",
        "ratelimited,12345,true,PT13S",
        "ratelimited,-1,true,PT1M",
        "rate_limited,-1,true,PT1M",
        "team_added_to_org,-1,true,PT1M"
    })
    void shouldWaitOutARateLimitedDeleteWithoutSpendingAnAttempt(
            String code, long retryAfterMillis, boolean admitted, Duration after) {
        var adapter = connected();
        retraction(RetractReason.ERASURE, RECENT);
        var limited = new SlackSendException(7L, "D1", code, retryAfterMillis);
        if (admitted) failsAfterAdmission(limited);
        else doThrow(limited).when(bound).delete(eq(RECENT), any());

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.NotWritten(after));
    }

    @ParameterizedTest
    @ValueSource(strings = {"transport_failure", "invalid_receipt", "internal_error"})
    void shouldReadAgainAfterADeleteWhoseOutcomeIsUnknown(String slackError) {
        var adapter = connected();
        retraction(RetractReason.ERASURE, RECENT);
        failsAfterAdmission(new SlackSendException(7L, "D1", slackError));

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Reread(Duration.ofSeconds(2)));
    }

    @Test
    void shouldNotDeleteWhenTheProofRefusesAtTheWriteFence() {
        var adapter = connected();
        var allowed = effect(EffectKind.RETRACT, retract(RetractReason.ERASURE, RECENT));
        when(runtime.check(REF, NO_READERS)).thenReturn(allowed, new Proof.Refused(ProofRefusal.AUTHORIZATION_CHANGED));
        doAnswer(call -> {
                    assertThat(call.<BooleanSupplier>getArgument(1).getAsBoolean())
                            .isFalse();
                    throw new SlackSendException(7L, "D1", "not_admitted");
                })
                .when(bound)
                .delete(eq(RECENT), any());

        assertThat(adapter.execute(attempt(false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN, ProofRefusal.AUTHORIZATION_CHANGED));
    }

    @Test
    void shouldHoldARetractionWhileSilentModeIsEngaged() {
        var adapter = connected();
        var allowed = effect(EffectKind.RETRACT, retract(RetractReason.ERASURE, RECENT), 3_600);
        when(runtime.check(REF, NO_READERS)).thenReturn(allowed);
        doThrow(new SlackSendException(7L, "D1", "silent_mode_engaged"))
                .when(bound)
                .delete(eq(RECENT), any());

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.NotWritten(Duration.ofMinutes(5)));
    }

    /**
     * An effect that ended or is gone, such as an answer that a Stop withdrew, ends its action instead of abandoning it
     * with the lane held: withdrawn before a write, unconfirmed once a write may have reached Slack.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEndTheActionOfAnEffectThatEndedInsteadOfAbandoningIt(boolean writeStarted) {
        when(proof.getIfAvailable()).thenReturn(runtime);
        when(runtime.observationTarget(REF)).thenReturn(Optional.empty());

        var result = adapter().execute(attempt(writeStarted));

        assertThat(result)
                .isEqualTo(
                        writeStarted
                                ? new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED)
                                : new ActionResult.Cancelled(ActionStopReason.WITHDRAWN, ProofRefusal.STOPPED));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldClaimNoCodeWhenTheConnectionIsGone(boolean writeStarted) {
        var adapter = retracting();
        retraction(RetractReason.ERASURE, RECENT);
        when(messages.getIfAvailable()).thenReturn(slack);
        when(slack.bind(eq(ROUTE), any())).thenReturn(Optional.empty());

        var result = adapter.execute(attempt(writeStarted));

        if (writeStarted) {
            assertThat(result).isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
        } else {
            assertKept(result, "NO_CONNECTION");
        }
    }

    @Test
    void shouldNotCallAReplyKeptWhenAnEarlierDeleteMayHaveRemovedIt() {
        var adapter = retracting();
        retraction(RetractReason.QUESTION_DELETED, OLD);

        assertThat(adapter.execute(attempt(true)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
    }

    @ParameterizedTest
    @CsvSource({"ERASURE, false, false", "ERASURE, true, false", "QUESTION_DELETED, true, true"})
    void shouldWaitWhileTheCredentialKeyIsMissing(RetractReason reason, boolean writeStarted, boolean keepsMarker) {
        var adapter = retracting();
        var allowed = effect(EffectKind.RETRACT, retract(reason, RECENT), 3_600);
        when(runtime.check(REF, NO_READERS)).thenReturn(allowed);
        when(messages.getIfAvailable()).thenReturn(slack);
        when(slack.bind(eq(ROUTE), any())).thenThrow(new MissingCredentialKeyException("no key"));

        Duration wait = Duration.ofMinutes(5);
        assertThat(adapter.execute(attempt(writeStarted)))
                .isEqualTo(keepsMarker ? new ActionResult.Reread(wait) : new ActionResult.NotWritten(wait));
    }

    @Test
    void shouldClaimNoCodeWhenSlackRefusesTheReadAfterAStartedDelete() {
        var adapter = connected();
        retraction(RetractReason.QUESTION_DELETED, RECENT);
        when(bound.readPost(ORIGINAL_KEY, 3)).thenThrow(new SlackSendException(7L, "D1", "token_revoked"));

        assertThat(adapter.execute(attempt(true)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
        verify(bound, never()).delete(anyString(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldNameAnUnreadableCredentialUnlessADeleteHadStarted(boolean writeStarted) {
        var adapter = retracting();
        retraction(RetractReason.ERASURE, RECENT);
        when(messages.getIfAvailable()).thenReturn(slack);
        CredentialUnreadableException unreadable = mock();
        when(slack.bind(eq(ROUTE), any())).thenThrow(unreadable);

        var result = adapter.execute(attempt(writeStarted));

        if (writeStarted) {
            assertThat(result).isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
        } else {
            assertKept(result, "CREDENTIAL_UNREADABLE");
        }
    }

    @Test
    void shouldLeaveAReceiptThatNamesNoTimeUnconfirmed() {
        var adapter = retracting();
        retraction(RetractReason.QUESTION_DELETED, "not-a-timestamp");

        assertThat(adapter.execute(attempt(false)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
        verify(messages, never()).getIfAvailable();
    }

    @Test
    void shouldDeleteAgainWhenTheReplyIsStillThereAfterAStartedDelete() {
        var adapter = connected();
        retraction(RetractReason.QUESTION_DELETED, RECENT);
        found(false, RECENT);

        assertThat(adapter.execute(attempt(true))).isEqualTo(new ActionResult.Absent(Duration.ofSeconds(2), false));
        verify(bound, never()).delete(anyString(), any());

        deletes(RECENT);
        assertThat(adapter.execute(attempt(false)))
                .as("the attempt after the proof")
                .isEqualTo(new ActionResult.Done(RECENT));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldNotCallAReplyAbsentThatSlackMayOnlyHide(boolean afterStartedDelete) {
        var adapter = connected();
        retraction(afterStartedDelete ? RetractReason.QUESTION_DELETED : RetractReason.ERASURE, HIDDEN);
        if (afterStartedDelete) {
            found(false);
        } else {
            doAnswer(call -> {
                        assertThat(call.<BooleanSupplier>getArgument(1).getAsBoolean())
                                .isTrue();
                        throw new SlackSendException(7L, "D1", "message_not_found");
                    })
                    .when(bound)
                    .delete(eq(HIDDEN), any());
        }

        assertThat(adapter.execute(attempt(afterStartedDelete)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
    }

    @Test
    void shouldNotDeleteAReplyThatPassesTheAgeLimitWhileTheWriteFenceRuns() {
        var adapter = connected();
        String ts = SlackTs.ofInstant(NOW.minus(Duration.ofHours(24)).plusSeconds(1));
        var allowed = effect(EffectKind.RETRACT, retract(RetractReason.QUESTION_DELETED, ts));
        when(runtime.check(REF, NO_READERS)).thenReturn(allowed).thenAnswer(call -> {
            now = NOW.plusSeconds(2);
            return allowed;
        });
        doAnswer(call -> {
                    assertThat(call.<BooleanSupplier>getArgument(1).getAsBoolean())
                            .isFalse();
                    throw new SlackSendException(7L, "D1", "not_admitted");
                })
                .when(bound)
                .delete(eq(ts), any());

        assertKept(adapter.execute(attempt(false)), "TOO_OLD");
        verify(runtime, times(2)).check(REF, NO_READERS);
    }

    @Test
    void shouldRefuseARetractionWhoseProofIsForAnotherKind() {
        var adapter = retracting();
        when(runtime.check(REF, NO_READERS))
                .thenReturn(effect(EffectKind.RECEIPT, new RenderProjection.FixedText(EffectKind.RECEIPT)));
        claimed = EffectKind.RETRACT;

        assertThat(adapter.execute(attempt(false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN, ProofRefusal.OBSERVATION_MISMATCH));
    }

    @Test
    void shouldPostNothingForAnUnpromptedNotice() {
        var adapter = ready();
        allow(effect(EffectKind.UNPROMPTED_NOTICE, new RenderProjection.FixedText(EffectKind.UNPROMPTED_NOTICE)));
        noPostYet();

        assertThat(adapter.execute(attempt(false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED));
        verify(bound, never()).post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any());
    }

    @ParameterizedTest
    @CsvSource({
        "The retry path has a test now., false, VERSION_STALE",
        "The retry path has no test., true, AUTHORIZATION_CHANGED"
    })
    void shouldNotWriteWhenTheAnswerChangedBetweenRenderAndTheWriteFence(
            String text, boolean appContinuation, ProofRefusal expected) {
        var adapter = ready();
        var rendered =
                effect(EffectKind.ANSWER, RenderProjection.Answer.of(ANSWER, "The retry path has no test.", false));
        var changed = new Proof.Allowed(rendered.intent(), RenderProjection.Answer.of(ANSWER, text, appContinuation));
        when(runtime.check(REF, OBSERVED)).thenReturn(rendered, changed);
        noPostYet();
        names("ASE");
        refuseAtTheFence();

        assertThat(adapter.execute(attempt(false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN, expected));
    }

    @ParameterizedTest
    @EnumSource(
            value = ProofRefusal.class,
            names = {"HELD", "NOTICE_UNCONFIRMED", "OBSERVATION_STALE"})
    void shouldDeferAnEffectThatMayNotGoYet(ProofRefusal reason) {
        var adapter = ready();
        when(runtime.check(REF, OBSERVED)).thenReturn(new Proof.Refused(reason));

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Defer(Duration.ofSeconds(2)));
        // The readback of a possible write spends its attempt.
        assertThat(adapter.execute(attempt(true))).isEqualTo(new ActionResult.Reread(Duration.ofSeconds(2)));
        verify(bound, never()).post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any());
    }

    @Test
    void shouldDeferWhenTheEffectIsHeldAtTheWriteFence() {
        var adapter = ready();
        var allowed = effect(EffectKind.RECEIPT, new RenderProjection.FixedText(EffectKind.RECEIPT));
        when(runtime.check(REF, OBSERVED)).thenReturn(allowed, new Proof.Refused(ProofRefusal.HELD));
        noPostYet();
        refuseAtTheFence();

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Defer(Duration.ofSeconds(2)));
    }

    @ParameterizedTest
    @ValueSource(longs = {120, 1})
    void shouldPostAgainWhenTheCompleteHistoryHoldsNoPostOfAStartedWrite(long secondsLeft) {
        var adapter = ready();
        allow(effect(EffectKind.RECEIPT, new RenderProjection.FixedText(EffectKind.RECEIPT), secondsLeft));
        noPostYet();

        assertThat(adapter.execute(attempt(true)))
                .isEqualTo(
                        secondsLeft > 2
                                ? new ActionResult.Absent(Duration.ofSeconds(2), false)
                                : new ActionResult.Cancelled(ActionStopReason.ABSENT));
        verify(bound, never()).post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any());
        if (secondsLeft <= 2) return;

        delivers();
        assertThat(adapter.execute(attempt(false)))
                .as("the attempt after the proof")
                .isEqualTo(new ActionResult.Done("101.000001"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEndRatherThanDeferWhenTheHistoryStaysUnreadable(boolean writeStarted) {
        var adapter = ready();
        when(runtime.check(REF, OBSERVED)).thenReturn(ALLOWED);
        when(bound.readPost(KEY, 3)).thenThrow(new SlackSendException(7L, "D1", "not_in_channel"));

        assertThat(adapter.execute(attempt(writeStarted)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
        verify(bound, never()).post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any());
    }

    @Test
    void shouldSpendTheAttemptWhenTheQuestionCannotBeRead() {
        when(proof.getIfAvailable()).thenReturn(runtime);
        when(runtime.observationTarget(REF))
                .thenReturn(Optional.of(new ObservationTarget(REF, ROUTE, EffectKind.RETENTION_NOTICE, 3L, 5L)));
        when(messages.getIfAvailable()).thenReturn(slack);
        when(slack.bind(eq(ROUTE), any())).thenReturn(Optional.of(bound));
        when(bound.observesAskerInDm()).thenThrow(new SlackSendException(7L, "D1", "not_in_channel"));
        var adapter = adapter();

        // The executor counts a thrown attempt against the action's limit.
        assertThatExceptionOfType(SlackSendException.class).isThrownBy(() -> adapter.execute(attempt(true)));
        verify(runtime, never()).check(any(), any());
    }

    @Test
    void shouldSettleReaperExpiryByTheOutboxActionId() {
        when(proof.getIfAvailable()).thenReturn(runtime);
        var id = UUID.randomUUID();

        adapter()
                .ended(new ActionEnded(
                        id,
                        7L,
                        ActionKind.MENTOR_EFFECT,
                        KEY,
                        Wanted.PRESENT,
                        ActionState.CANCELLED,
                        ActionStopReason.EXPIRED,
                        null,
                        null,
                        false));

        verify(runtime).settleAction(id, new EffectOutcome.Expired());
    }

    @Test
    void shouldDeclineAllClaimsWithoutTheMentorRuntimeProof() {
        assertThat(adapter().variants()).isSameAs(ActionVariants.none());
    }

    @Test
    void shouldRejectEndingTheOutboxActionWhenSettlementIsUnavailable() {
        var ended = new ActionEnded(
                UUID.randomUUID(),
                7L,
                ActionKind.MENTOR_EFFECT,
                KEY,
                Wanted.PRESENT,
                ActionState.DONE,
                ActionStopReason.COMPLETED,
                "101.000001",
                null,
                false);

        assertThatIllegalStateException().isThrownBy(() -> adapter().ended(ended));
    }

    /** Slack can throttle in the body of an HTTP 200 response, with no retry time; the readback reads again. */
    @ParameterizedTest
    @CsvSource({"ratelimited,false", "rate_limited,true"})
    void shouldReadAgainWhenSlackThrottlesInTheResponseBody(String code, boolean writeStarted) {
        var adapter = ready();
        when(runtime.check(REF, OBSERVED)).thenReturn(ALLOWED);
        when(bound.readPost(KEY, 3)).thenThrow(new SlackSendException(7L, "D1", code));

        Duration delay = Duration.ofMinutes(1);
        assertThat(adapter.execute(attempt(writeStarted)))
                .isEqualTo(writeStarted ? new ActionResult.Reread(delay) : new ActionResult.Retry(delay));
        verify(bound, never()).post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any());
    }

    /** Review probe: a read that Slack refused proves nothing, so it must not end the once-only notice. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRetryFailedReadbackAndPreserveAnyWriteMarker(boolean writeStarted) {
        var adapter = ready();
        when(runtime.check(REF, OBSERVED)).thenReturn(ALLOWED);
        when(bound.readPost(KEY, 3)).thenThrow(new SlackSendException(7L, "D1", "transport_failure"));

        Duration delay = Duration.ofSeconds(2);
        assertThat(adapter.execute(attempt(writeStarted)))
                .isEqualTo(writeStarted ? new ActionResult.Reread(delay) : new ActionResult.Retry(delay));
        verify(bound, never()).post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any());
    }

    /** Review probe: a post that failed before its send boundary wrote nothing and was refused by nobody. */
    @Test
    void shouldRetryWhenSlackConnectionFailsBeforeAdmission() {
        var adapter = ready();
        when(runtime.check(REF, OBSERVED)).thenReturn(ALLOWED);
        readyToPost();
        // The send fence is a network interceptor: a connect failure never asks it for admission.
        when(bound.post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any()))
                .thenThrow(new SlackSendException(7L, "D1", "transport_failure"));

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Retry(Duration.ofSeconds(2)));
    }

    @ParameterizedTest
    @ValueSource(longs = {12_345, 120_000})
    void shouldRespectTheReadbackRateLimitWithinTheOriginalDeadline(long retryAfterMillis) {
        var adapter = ready();
        when(runtime.check(REF, OBSERVED)).thenReturn(ALLOWED);
        when(bound.readPost(KEY, 3)).thenThrow(new SlackSendException(7L, "D1", "ratelimited", retryAfterMillis));

        assertThat(adapter.execute(attempt(true)))
                .isEqualTo(
                        retryAfterMillis == 12_345
                                ? new ActionResult.Reread(Duration.ofSeconds(13))
                                : new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
        verify(bound, never()).post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any());
    }

    private MentorSlackEffectAdapter ready() {
        claims();
        when(messages.getIfAvailable()).thenReturn(slack);
        when(slack.bind(eq(ROUTE), any())).thenReturn(Optional.of(bound));
        when(bound.observesAskerInDm()).thenReturn(true);
        return adapter();
    }

    /** A claimed effect whose proof runs; the claim's kind is the one the test's effect has. */
    private void claims() {
        when(proof.getIfAvailable()).thenReturn(runtime);
        when(runtime.observationTarget(REF))
                .thenAnswer(call -> Optional.of(new ObservationTarget(REF, ROUTE, claimed, 3L, 5L)));
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }

    /** A claimed retraction that has not reached Slack. */
    private MentorSlackEffectAdapter retracting() {
        claimed = EffectKind.RETRACT;
        claims();
        return adapter();
    }

    /** A claimed retraction whose route has a connection. */
    private MentorSlackEffectAdapter connected() {
        var adapter = retracting();
        when(messages.getIfAvailable()).thenReturn(slack);
        when(slack.bind(eq(ROUTE), any())).thenReturn(Optional.of(bound));
        return adapter;
    }

    private static RenderProjection.Retract retract(RetractReason reason, @Nullable String providerRef) {
        return new RenderProjection.Retract(new EffectRef(UUID.randomUUID()), ORIGINAL_KEY, providerRef, reason);
    }

    private Proof.Allowed retraction(RetractReason reason, @Nullable String providerRef) {
        var allowed = effect(EffectKind.RETRACT, retract(reason, providerRef));
        when(runtime.check(REF, NO_READERS)).thenReturn(allowed);
        return allowed;
    }

    private void found(boolean more, String... ts) {
        when(bound.readPost(ORIGINAL_KEY, 3)).thenReturn(new SlackMessageService.Matches(List.of(ts), more));
    }

    private void deletes(String ts) {
        doAnswer(call -> {
                    assertThat(call.<BooleanSupplier>getArgument(1).getAsBoolean())
                            .isTrue();
                    return null;
                })
                .when(bound)
                .delete(eq(ts), any());
    }

    private void failsAfterAdmission(SlackSendException failure) {
        doAnswer(call -> {
                    assertThat(call.<BooleanSupplier>getArgument(1).getAsBoolean())
                            .isTrue();
                    throw failure;
                })
                .when(bound)
                .delete(eq(RECENT), any());
    }

    @ParameterizedTest
    @EnumSource(value = EffectKind.class, names = "RETRACT", mode = EnumSource.Mode.EXCLUDE)
    void shouldFindAPostOfEachKindByItsKeyWhenARestoreChecksIt(EffectKind kind) {
        var adapter = checks(kind, KEY, null);
        when(bound.readPost(KEY, 3)).thenReturn(new SlackMessageService.Matches(List.of("101.000001"), false));

        assertThat(adapter.check(restoreCheck(7L))).isEqualTo(new CheckResult.Found("101.000001"));
        verify(bound, never()).post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any());
        verify(bound, never()).delete(anyString(), any());
    }

    /**
     * The send writes the effect's delivery key into the post, and a restore reads Slack by the same key: for the
     * effect itself, and for the original that a retract removes (ADR 0151). The fake history holds each post under the
     * key that the send wrote, so a restore that read by any other value would find nothing.
     */
    @ParameterizedTest
    @EnumSource(
            value = EffectKind.class,
            names = {"ANSWER", "RETRACT"})
    void shouldFindOnRestoreThePostThatTheSendWroteUnderTheSameKey(EffectKind checked) {
        Map<String, String> history = new HashMap<>();
        when(bound.readPost(anyString(), eq(3)))
                .thenAnswer(call -> new SlackMessageService.Matches(
                        Optional.ofNullable(history.get(call.<String>getArgument(0))).stream()
                                .toList(),
                        false));
        when(bound.post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any()))
                .thenAnswer(call -> {
                    history.put(call.<DeliveryKeys.SlackPayload>getArgument(2).key(), RECENT);
                    return new SlackMessageService.Posted("D1", RECENT);
                });
        var adapter = ready();
        allow(effect(EffectKind.ANSWER, RenderProjection.Answer.of(ANSWER, "Add a test for the retry path.", false)));
        names("ASE");

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Done(RECENT));

        // The runtime names the answer's key for its own check, and the same key as the original of its retract.
        boolean retract = checked == EffectKind.RETRACT;
        when(runtime.restoreReadback(REF))
                .thenReturn(Optional.of(new RestoreReadback(checked, ROUTE, KEY, retract ? RECENT : null)));
        // A retract whose original is still there runs; an answer that Slack holds ends as found.
        assertThat(adapter.check(restoreCheck(7L)))
                .isEqualTo(retract ? new CheckResult.Absent() : new CheckResult.Found(RECENT));
        verify(bound, times(2)).readPost(KEY, 3);
        verify(bound, never()).delete(anyString(), any());
    }

    @Test
    void shouldLetAnEffectRunWhenItsCompleteHistoryHoldsNoPost() {
        var adapter = checks(EffectKind.ANSWER, KEY, null);
        noPostYet();

        assertThat(adapter.check(restoreCheck(7L))).isEqualTo(new CheckResult.Absent());
        verify(bound, never()).post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNotProveAnEffectWhenTheHistoryIsIncompleteOrHoldsTwoPosts(boolean more) {
        var adapter = checks(EffectKind.RECEIPT, KEY, null);
        when(bound.readPost(KEY, 3))
                .thenReturn(
                        new SlackMessageService.Matches(more ? List.of() : List.of("101.000001", "102.000001"), more));

        assertThat(adapter.check(restoreCheck(7L))).isEqualTo(new CheckResult.Unprovable("WRITE_UNCONFIRMED"));
    }

    @Test
    void shouldEndARetractAsDoneWhenTheOriginalPostIsGone() {
        var adapter = checks(EffectKind.RETRACT, ORIGINAL_KEY, RECENT);
        when(bound.readPost(ORIGINAL_KEY, 3)).thenReturn(new SlackMessageService.Matches(List.of(), false));

        assertThat(adapter.check(restoreCheck(7L))).isEqualTo(new CheckResult.Found(RECENT));
        verify(bound, never()).delete(anyString(), any());
    }

    /** With a receipt, the live retract deletes at it without a read, so more history changes nothing. */
    @ParameterizedTest
    @CsvSource({"true,false", "false,false", "true,true"})
    void shouldLetARetractRunWhenTheOriginalPostIsStillThere(boolean receipt, boolean more) {
        var adapter = checks(EffectKind.RETRACT, ORIGINAL_KEY, receipt ? RECENT : null);
        when(bound.readPost(ORIGINAL_KEY, 3)).thenReturn(new SlackMessageService.Matches(List.of(RECENT), more));

        assertThat(adapter.check(restoreCheck(7L))).isEqualTo(new CheckResult.Absent());
        verify(bound, never()).delete(anyString(), any());
    }

    /** Without a receipt, a done removal would settle unconfirmed; the retract reads the same absence and ends ABSENT. */
    @Test
    void shouldLetARetractRunWhenTheOriginalPostIsGoneAndHadNoReceipt() {
        var adapter = checks(EffectKind.RETRACT, ORIGINAL_KEY, null);
        when(bound.readPost(ORIGINAL_KEY, 3)).thenReturn(new SlackMessageService.Matches(List.of(), false));

        assertThat(adapter.check(restoreCheck(7L))).isEqualTo(new CheckResult.Absent());
    }

    /** The live retract deletes at the receipt without reading, so an incomplete read must not end it. */
    @Test
    void shouldLetARetractWithAReceiptRunWhenTheReadIsIncomplete() {
        var adapter = checks(EffectKind.RETRACT, ORIGINAL_KEY, RECENT);
        when(bound.readPost(ORIGINAL_KEY, 3)).thenReturn(new SlackMessageService.Matches(List.of(), true));

        assertThat(adapter.check(restoreCheck(7L))).isEqualTo(new CheckResult.Located());
    }

    /** Slack hides a post after 90 days and still keeps it, so only the live retract's own delete can remove it. */
    @ParameterizedTest
    @CsvSource({"88,FOUND", "90,LOCATED", "100,LOCATED"})
    void shouldLetARetractRunWhenSlackMayOnlyHideItsGonePost(long days, String result) {
        String receipt = SlackTs.ofInstant(NOW.minus(Duration.ofDays(days)));
        var adapter = checks(EffectKind.RETRACT, ORIGINAL_KEY, receipt);
        when(bound.readPost(ORIGINAL_KEY, 3)).thenReturn(new SlackMessageService.Matches(List.of(), false));

        assertThat(adapter.check(restoreCheck(7L)))
                .isEqualTo(result.equals("FOUND") ? new CheckResult.Found(receipt) : new CheckResult.Located());
    }

    @ParameterizedTest
    @CsvSource({"none,false,true", "mine,false,true", "other,true,false", "two,true,false", "unparseable,false,false"})
    void shouldNotProveARetractWhoseReadOrReceiptProvesNothing(String post, boolean receipt, boolean more) {
        String ts = post.equals("unparseable") ? "not-a-time" : RECENT;
        var adapter = checks(EffectKind.RETRACT, ORIGINAL_KEY, receipt || post.equals("unparseable") ? ts : null);
        List<String> matches = switch (post) {
            case "mine" -> List.of(RECENT);
            case "other" -> List.of(OLD);
            case "two" -> List.of(RECENT, OLD);
            default -> List.of();
        };
        when(bound.readPost(ORIGINAL_KEY, 3)).thenReturn(new SlackMessageService.Matches(matches, more));

        assertThat(adapter.check(restoreCheck(7L))).isEqualTo(new CheckResult.Unprovable("WRITE_UNCONFIRMED"));
    }

    @Test
    void shouldNotProveAnEffectWhoseKeyIsBlank() {
        when(proof.getIfAvailable()).thenReturn(runtime);
        when(runtime.restoreReadback(REF))
                .thenReturn(Optional.of(new RestoreReadback(EffectKind.ANSWER, ROUTE, " ", null)));

        assertThat(adapter().check(restoreCheck(7L))).isEqualTo(new CheckResult.Unprovable("WRITE_UNCONFIRMED"));
        verify(messages, never()).getIfAvailable();
    }

    @ParameterizedTest
    @CsvSource({
        "ratelimited,ANSWER",
        "unreachable,ANSWER",
        "ratelimited,RETRACT",
        "body-ratelimited,ANSWER",
        "body-rate_limited,RETRACT"
    })
    void shouldKeepTheBarrierWhileASlackReadCanPassWithTime(String failure, EffectKind kind) {
        var adapter = checks(kind, KEY, null);
        when(bound.readPost(KEY, 3))
                .thenThrow(
                        switch (failure) {
                            case "ratelimited" -> new SlackSendException(7L, "D1", "ratelimited", 30_000);
                            case "unreachable" -> new SlackSendException(7L, "D1", "request_timeout");
                            // An HTTP 200 response whose body names the throttle carries no retry time.
                            default -> new SlackSendException(7L, "D1", failure.substring("body-".length()));
                        });

        assertThat(adapter.check(restoreCheck(7L))).isEqualTo(new CheckResult.Unknown());
    }

    /** The operator restores the key, and the same token reads again. */
    @Test
    void shouldThrowSoTheBarrierStaysWhileTheCredentialKeyIsMissing() {
        when(proof.getIfAvailable()).thenReturn(runtime);
        when(runtime.restoreReadback(REF))
                .thenReturn(Optional.of(new RestoreReadback(EffectKind.ANSWER, ROUTE, KEY, null)));
        when(messages.getIfAvailable()).thenReturn(slack);
        when(slack.bind(eq(ROUTE), any())).thenThrow(new MissingCredentialKeyException("gone"));

        assertThatExceptionOfType(MissingCredentialKeyException.class)
                .isThrownBy(() -> adapter().check(restoreCheck(7L)));
    }

    @ParameterizedTest
    @CsvSource({"token_revoked,ANSWER", "invalid_auth,RETRACT", "channel_not_found,RECEIPT"})
    void shouldNotProveAnEffectWhenSlackRefusesTheReadForGood(String code, EffectKind kind) {
        var adapter = checks(kind, KEY, null);
        when(bound.readPost(KEY, 3)).thenThrow(new SlackSendException(7L, "D1", code));

        assertThat(adapter.check(restoreCheck(7L))).isEqualTo(new CheckResult.Unprovable(code));
    }

    @Test
    void shouldNotProveAnEffectWhoseCredentialCannotBeRead() {
        when(proof.getIfAvailable()).thenReturn(runtime);
        when(runtime.restoreReadback(REF))
                .thenReturn(Optional.of(new RestoreReadback(EffectKind.ANSWER, ROUTE, KEY, null)));
        when(messages.getIfAvailable()).thenReturn(slack);
        when(slack.bind(eq(ROUTE), any())).thenThrow(mock(CredentialUnreadableException.class));

        assertThat(adapter().check(restoreCheck(7L))).isEqualTo(new CheckResult.Unprovable("CREDENTIAL_UNREADABLE"));
    }

    /** With a receipt, the live retract deletes without a read and records its own refusal if the delete fails. */
    @ParameterizedTest
    @ValueSource(strings = {"token_revoked", "credential"})
    void shouldLetARetractWithAReceiptRunWhenItsReadFailsForGood(String failure) {
        when(proof.getIfAvailable()).thenReturn(runtime);
        when(runtime.restoreReadback(REF))
                .thenReturn(Optional.of(new RestoreReadback(EffectKind.RETRACT, ROUTE, ORIGINAL_KEY, RECENT)));
        when(messages.getIfAvailable()).thenReturn(slack);
        if (failure.equals("credential")) {
            when(slack.bind(eq(ROUTE), any())).thenThrow(mock(CredentialUnreadableException.class));
        } else {
            when(slack.bind(eq(ROUTE), any())).thenReturn(Optional.of(bound));
            when(bound.readPost(ORIGINAL_KEY, 3)).thenThrow(new SlackSendException(7L, "D1", failure));
        }

        assertThat(adapter().check(restoreCheck(7L))).isEqualTo(new CheckResult.Located());
        verify(bound, never()).delete(anyString(), any());
    }

    /** A retract runs instead, so that it records its own refusal; a post that may exist is never reported refused. */
    @ParameterizedTest
    @CsvSource({"ANSWER,false", "RETRACT,true"})
    void shouldEndAnEffectOrRunARetractWhoseRouteHasNoConnection(EffectKind kind, boolean runs) {
        when(proof.getIfAvailable()).thenReturn(runtime);
        when(runtime.restoreReadback(REF))
                .thenReturn(Optional.of(new RestoreReadback(kind, ROUTE, KEY, runs ? RECENT : null)));
        when(messages.getIfAvailable()).thenReturn(slack);
        when(slack.bind(eq(ROUTE), any())).thenReturn(Optional.empty());

        assertThat(adapter().check(restoreCheck(7L)))
                .isEqualTo(runs ? new CheckResult.Located() : new CheckResult.Unprovable("NO_CONNECTION"));
    }

    @Test
    void shouldNotProveAnEffectWhoseRowIsGone() {
        when(proof.getIfAvailable()).thenReturn(runtime);
        when(runtime.restoreReadback(REF)).thenReturn(Optional.empty());

        assertThat(adapter().check(restoreCheck(7L))).isEqualTo(new CheckResult.Unprovable("EFFECT_GONE"));
        verify(messages, never()).getIfAvailable();
    }

    @Test
    void shouldReadNoOtherWorkspacesSlackAndKnowNothingWithoutTheRuntime() {
        when(proof.getIfAvailable()).thenReturn(null, runtime);
        when(runtime.restoreReadback(REF))
                .thenReturn(Optional.of(new RestoreReadback(EffectKind.ANSWER, ROUTE, KEY, null)));
        var adapter = adapter();

        assertThat(adapter.check(restoreCheck(7L))).isEqualTo(new CheckResult.Unknown());
        assertThat(adapter.check(restoreCheck(8L))).isEqualTo(new CheckResult.Unprovable("OBSERVATION_MISMATCH"));
        verify(messages, never()).getIfAvailable();
    }

    private MentorSlackEffectAdapter checks(EffectKind kind, String key, @Nullable String receipt) {
        when(proof.getIfAvailable()).thenReturn(runtime);
        when(runtime.restoreReadback(REF)).thenReturn(Optional.of(new RestoreReadback(kind, ROUTE, key, receipt)));
        when(messages.getIfAvailable()).thenReturn(slack);
        when(slack.bind(eq(ROUTE), any())).thenReturn(Optional.of(bound));
        return adapter();
    }

    private ActionCheck restoreCheck(long workspace) {
        return new ActionCheck(
                UUID.randomUUID(),
                workspace,
                ActionKind.MENTOR_EFFECT,
                KEY,
                "v0:" + KEY,
                mapper.valueToTree(new MentorSlackEffectAdapter.Payload(REF.effectId())),
                null,
                null,
                NOW.minusSeconds(60),
                false);
    }

    private static void assertKept(ActionResult result, String code) {
        assertThat(result).isInstanceOfSatisfying(ActionResult.Cancelled.class, cancelled -> {
            assertThat(cancelled.reason()).isEqualTo(ActionStopReason.REJECTED);
            assertThat(Objects.requireNonNull(cancelled.decision()).name()).isEqualTo(code);
        });
    }

    private MentorSlackEffectAdapter adapter() {
        var clock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now;
            }
        };
        return new MentorSlackEffectAdapter(messages, links, proof, linkHosts, workspaces, mapper, clock, transactions);
    }

    private Proof.Allowed effect(EffectKind kind, RenderProjection render) {
        return effect(kind, render, 120);
    }

    private Proof.Allowed effect(EffectKind kind, RenderProjection render, long secondsLeft) {
        claimed = kind;
        var intent = ALLOWED.intent();
        return new Proof.Allowed(
                new EffectIntent(
                        REF,
                        KEY,
                        kind,
                        kind == EffectKind.RETENTION_NOTICE || kind == EffectKind.UNPROMPTED_NOTICE
                                ? null
                                : new RequestRef(REQUEST, 1),
                        intent.audience(),
                        ROUTE,
                        intent.scope(),
                        kind == EffectKind.ANSWER ? new BasisRef(REQUEST) : null,
                        NOW.plusSeconds(secondsLeft)),
                render);
    }

    private void allow(Proof.Allowed allowed) {
        when(runtime.check(REF, OBSERVED)).thenReturn(allowed);
    }

    private void noPostYet() {
        when(bound.readPost(KEY, 3)).thenReturn(new SlackMessageService.Matches(List.of(), false));
    }

    private void webAddress() {
        when(links.getIfAvailable()).thenReturn(app);
        when(workspaces.find(7L))
                .thenReturn(Optional.of(new WorkspaceFacts(7L, "ase", "ASE", false, WorkspaceFacts.State.ACTIVE)));
        when(app.conversationUrl("ase")).thenReturn(OPEN_URL);
    }

    private void names(String workspace) {
        when(linkHosts.forWorkspace(7L)).thenReturn(Set.of("github.com"));
        when(workspaces.find(7L))
                .thenReturn(Optional.of(new WorkspaceFacts(7L, "ase", workspace, false, WorkspaceFacts.State.ACTIVE)));
    }

    private void delivers() {
        when(bound.post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any()))
                .thenAnswer(call -> {
                    assertThat(call.<BooleanSupplier>getArgument(3).getAsBoolean())
                            .isTrue();
                    return new SlackMessageService.Posted("D1", "101.000001");
                });
    }

    private void refuseAtTheFence() {
        when(bound.post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any()))
                .thenAnswer(call -> {
                    assertThat(call.<BooleanSupplier>getArgument(3).getAsBoolean())
                            .isFalse();
                    throw new SlackSendException(7L, "D1", "not_admitted");
                });
    }

    /** The blocks of the one admitted post under this notification text. */
    private List<LayoutBlock> posted(String fallback) {
        verify(bound).post(blocks.capture(), eq(fallback), any(DeliveryKeys.SlackPayload.class), any());
        return blocks.getValue();
    }

    private static String markdown(LayoutBlock block) {
        return ((MarkdownBlock) block).getText();
    }

    private static void assertOpensTheRequest(LayoutBlock block) {
        assertThat(block)
                .isInstanceOfSatisfying(
                        ActionsBlock.class,
                        actions -> assertThat(actions.getElements())
                                .singleElement()
                                .isInstanceOfSatisfying(ButtonElement.class, button -> {
                                    assertThat(button.getUrl()).isEqualTo(OPEN_URL);
                                    assertThat(button.getText().getText()).isEqualTo("Open in app");
                                }));
    }

    private void readyToPost() {
        when(bound.readPost(KEY, 3)).thenReturn(new SlackMessageService.Matches(List.of(), false));
        when(links.getIfAvailable()).thenReturn(app);
        when(app.userSettingsUrl()).thenReturn("https://app.example.test/settings");
    }

    private ActionAttempt attempt(boolean started) {
        return new ActionAttempt(
                UUID.randomUUID(),
                7L,
                ActionKind.MENTOR_EFFECT,
                KEY,
                "v0:key",
                mapper.valueToTree(new MentorSlackEffectAdapter.Payload(REF.effectId())),
                1,
                3L,
                started,
                false,
                null,
                BooleanSupplier::getAsBoolean,
                null);
    }

    @Test
    void shouldWithholdAnEffectOfAWorkspaceThatIsNotActive() {
        when(proof.getIfAvailable()).thenReturn(runtime);
        when(runtime.observationTarget(REF))
                .thenReturn(Optional.of(new ObservationTarget(REF, ROUTE, EffectKind.ANSWER, 3L, 5L)));
        when(messages.getIfAvailable()).thenReturn(slack);
        when(slack.bind(ROUTE, ConnectionPurpose.WORK)).thenReturn(Optional.empty());
        suspended();

        assertThat(adapter().execute(attempt(false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.WORKSPACE_INACTIVE));
        assertThat(adapter().execute(attempt(true)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
    }

    @Test
    void shouldWithholdAnEffectWhenTheWorkspaceStopsBeforeTheSend() {
        var adapter = ready();
        when(runtime.check(REF, OBSERVED)).thenReturn(ALLOWED);
        readyToPost();
        when(bound.post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any()))
                .thenThrow(new SlackSendException(7L, "D1", "no_active_slack_connection"));
        suspended();

        assertThat(adapter.execute(attempt(false)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.WORKSPACE_INACTIVE));
    }

    @Test
    void shouldDeleteForAnErasureWhileTheWorkspaceIsNotActive() {
        var adapter = connected();
        retraction(RetractReason.ERASURE, RECENT);
        deletes(RECENT);

        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Done(RECENT));
        verify(slack).bind(ROUTE, ConnectionPurpose.PERSON_ERASURE);
    }

    @ParameterizedTest
    @CsvSource({"3600, true", "60, false"})
    void shouldKeepTheReplyToADeletedQuestionUntilTheWorkspaceResumes(long secondsLeft, boolean waits) {
        var adapter = retracting();
        var allowed = effect(EffectKind.RETRACT, retract(RetractReason.QUESTION_DELETED, RECENT), secondsLeft);
        when(runtime.check(REF, NO_READERS)).thenReturn(allowed);
        when(messages.getIfAvailable()).thenReturn(slack);
        when(slack.bind(ROUTE, ConnectionPurpose.WORK)).thenReturn(Optional.empty());
        suspended();

        assertThat(adapter.execute(attempt(false)))
                .isEqualTo(
                        waits
                                ? new ActionResult.NotWritten(Duration.ofMinutes(5))
                                : new ActionResult.Cancelled(ActionStopReason.WORKSPACE_INACTIVE));
    }

    private void suspended() {
        when(workspaces.find(7L))
                .thenReturn(Optional.of(new WorkspaceFacts(7L, "ase", "Team", false, WorkspaceFacts.State.SUSPENDED)));
    }
}

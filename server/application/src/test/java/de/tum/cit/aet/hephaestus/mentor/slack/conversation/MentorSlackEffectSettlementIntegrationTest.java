package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.mentor.slack.SlackHephaestusUiLinks;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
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
import de.tum.cit.aet.hephaestus.mentor.spi.RenderProjection;
import de.tum.cit.aet.hephaestus.mentor.spi.RequestRef;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractReason;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.ModelLinkHosts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * How each mentor effect kind ends in the real outbox, and the outcome that the runtime gets for the outbox action's id.
 * The test's executor carries its own adapter with a stand-in runtime and Slack; the application's adapter admits no
 * mentor action while no runtime proof exists, so only the test claims these rows.
 */
class MentorSlackEffectSettlementIntegrationTest extends BaseIntegrationTest {
    private static final long WORKSPACE = 997_981L;
    private static final Route ROUTE =
            new Route(Transport.SLACK, "T1", "D1", null, "100.000001", WORKSPACE, 42L, 9L, "U1");

    @Autowired
    private AgentActions actions;

    @Autowired
    private ModelLinkHosts linkHosts;

    @Autowired
    private WorkspaceSummaryQuery workspaces;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private ApplicationContext context;

    private enum Ending {
        DELIVERED,
        UNCONFIRMED,
        EXPIRED,
        REFUSED_BY_THE_PROOF,
        REFUSED_BY_SLACK
    }

    /** Each kind that posts: a retraction deletes a post instead, below, and an unprompted notice has no copy. */
    static Stream<Arguments> kindsAndEndings() {
        return Arrays.stream(EffectKind.values())
                .filter(kind -> kind != EffectKind.RETRACT && kind != EffectKind.UNPROMPTED_NOTICE)
                .flatMap(kind -> Arrays.stream(Ending.values()).map(ending -> Arguments.of(kind, ending)));
    }

    @ParameterizedTest
    @MethodSource("kindsAndEndings")
    void shouldSettleTheEffectByItsActionId(EffectKind kind, Ending ending) {
        workspace();
        var ref = new EffectRef(UUID.randomUUID());
        String key = "test-effect:" + ref.effectId();
        var intent = new EffectIntent(
                ref,
                key,
                kind,
                kind == EffectKind.RETENTION_NOTICE ? null : new RequestRef(UUID.randomUUID(), 1),
                new Audience(Transport.SLACK, 42L, "D1", null),
                ROUTE,
                new ScopeStamp(9L, 0L, 5L, 0L, new AuthorityScope.Slack(WORKSPACE, 42L, 0L, "U1")),
                kind == EffectKind.ANSWER ? new BasisRef(UUID.randomUUID()) : null,
                Instant.now().plusSeconds(120));
        RenderProjection render = kind == EffectKind.ANSWER
                ? RenderProjection.Answer.of(UUID.randomUUID(), "Add a test for the retry path.", true)
                : new RenderProjection.FixedText(kind);
        var allowed = new Proof.Allowed(intent, render);
        UUID action = actions.enqueue(ActionRequest.keyedByIdempotency(
                ActionKind.MENTOR_EFFECT,
                WORKSPACE,
                key,
                key,
                JsonNodeFactory.instance
                        .objectNode()
                        .put("effectId", ref.effectId().toString()),
                new ActionRequest.Options(null, 3, null, null, new RestoreScope.SourceTime(Instant.EPOCH))));

        MentorEffectProof runtime = mock();
        when(runtime.observationTarget(ref))
                .thenAnswer(call -> Optional.of(new ObservationTarget(ref, ROUTE, kind, epoch(action), 5L)));
        if (ending == Ending.REFUSED_BY_THE_PROOF) {
            when(runtime.check(any(), any())).thenReturn(allowed, new Proof.Refused(ProofRefusal.STOPPED));
        } else {
            when(runtime.check(any(), any())).thenReturn(allowed);
        }
        var slack = new SlackDm(ROUTE);
        if (ending == Ending.UNCONFIRMED) slack.neverEnds();
        if (ending == Ending.EXPIRED) slack.limitsWrites(Duration.ofMinutes(10));
        if (ending == Ending.REFUSED_BY_SLACK) slack.refusesWrites("restricted_action");

        assertThat(executor(runtime, slack).runNow(action)).isPresent();

        verify(runtime)
                .settleAction(
                        action,
                        switch (ending) {
                            case DELIVERED -> new EffectOutcome.Delivered(SlackDm.POSTED);
                            case UNCONFIRMED -> new EffectOutcome.Unconfirmed();
                            case EXPIRED -> new EffectOutcome.Expired();
                            case REFUSED_BY_THE_PROOF -> new EffectOutcome.Refused("STOPPED");
                            case REFUSED_BY_SLACK -> new EffectOutcome.Refused("REJECTED");
                        });
        assertThat(slack.requests(SlackDm.POST))
                .isEqualTo(ending == Ending.UNCONFIRMED || ending == Ending.REFUSED_BY_THE_PROOF ? 0 : 1);
        // One page shows the asker's question. The search for an earlier post reads up to three.
        assertThat(slack.requests(SlackDm.READ)).isEqualTo(ending == Ending.UNCONFIRMED ? 4 : 2);
    }

    /**
     * A Stop withdrew the answer after its action was enqueued. The runtime has no target for it, so the action ends at
     * once as withdrawn, and the person's shared lane is free for their next answer without waiting out a lease.
     */
    @Test
    void shouldEndTheActionOfAWithdrawnAnswerAtOnceAsWithdrawn() {
        workspace();
        var ref = new EffectRef(UUID.randomUUID());
        String key = "test-effect:" + ref.effectId();
        UUID action = actions.enqueue(ActionRequest.keyedByIdempotency(
                ActionKind.MENTOR_EFFECT,
                WORKSPACE,
                "test-lane:" + ref.effectId(),
                key,
                JsonNodeFactory.instance
                        .objectNode()
                        .put("effectId", ref.effectId().toString()),
                new ActionRequest.Options(null, 3, null, null, new RestoreScope.SourceTime(Instant.EPOCH))));
        MentorEffectProof runtime = mock();
        when(runtime.observationTarget(ref)).thenReturn(Optional.empty());
        var slack = new SlackDm(ROUTE);

        assertThat(executor(runtime, slack).runNow(action)).isPresent();

        assertThat(jdbc.queryForMap("SELECT state, stop_reason FROM agent_action WHERE id = ?", action))
                .containsEntry("state", "CANCELLED")
                .containsEntry("stop_reason", "WITHDRAWN");
        verify(runtime).settleAction(action, new EffectOutcome.Refused("STOPPED"));
        assertThat(slack.requests()).isEmpty();
    }

    private enum Removal {
        DELETED,
        ABSENT,
        TOO_OLD,
        UNCONFIRMED,
        EXPIRED,
        REFUSED_BY_THE_PROOF,
        REFUSED_BY_SLACK
    }

    @ParameterizedTest
    @EnumSource(Removal.class)
    void shouldSettleARetractionByItsActionId(Removal removal) {
        workspace();
        var ref = new EffectRef(UUID.randomUUID());
        String key = "retract:" + ref.effectId();
        String ts = SlackTs.ofInstant(Instant.now().minus(Duration.ofHours(removal == Removal.TOO_OLD ? 25 : 1)));
        var allowed = new Proof.Allowed(
                new EffectIntent(
                        ref,
                        key,
                        EffectKind.RETRACT,
                        new RequestRef(UUID.randomUUID(), 1),
                        new Audience(Transport.SLACK, 42L, "D1", null),
                        ROUTE,
                        new ScopeStamp(9L, 0L, 5L, 0L, new AuthorityScope.Slack(WORKSPACE, 42L, 0L, "U1")),
                        null,
                        Instant.now().plusSeconds(120)),
                new RenderProjection.Retract(
                        new EffectRef(UUID.randomUUID()),
                        "original-key",
                        removal == Removal.UNCONFIRMED ? null : ts,
                        RetractReason.QUESTION_DELETED));
        UUID action = actions.enqueue(ActionRequest.keyedByIdempotency(
                ActionKind.MENTOR_EFFECT,
                WORKSPACE,
                key,
                key,
                JsonNodeFactory.instance
                        .objectNode()
                        .put("effectId", ref.effectId().toString()),
                new ActionRequest.Options(null, 3, null, null, new RestoreScope.SourceTime(Instant.EPOCH))));

        MentorEffectProof runtime = mock();
        when(runtime.observationTarget(ref))
                .thenAnswer(
                        call -> Optional.of(new ObservationTarget(ref, ROUTE, EffectKind.RETRACT, epoch(action), 5L)));
        if (removal == Removal.REFUSED_BY_THE_PROOF) {
            when(runtime.check(any(), any())).thenReturn(allowed, new Proof.Refused(ProofRefusal.STOPPED));
        } else {
            when(runtime.check(any(), any())).thenReturn(allowed);
        }
        var slack = new SlackDm(ROUTE);
        slack.neverEnds();
        if (removal == Removal.ABSENT) slack.refusesWrites("message_not_found");
        if (removal == Removal.EXPIRED) slack.limitsWrites(Duration.ofMinutes(10));
        if (removal == Removal.REFUSED_BY_SLACK) slack.refusesWrites("cant_delete_message");

        assertThat(executor(runtime, slack).runNow(action)).isPresent();

        verify(runtime)
                .settleAction(
                        action,
                        switch (removal) {
                            case DELETED -> new EffectOutcome.Delivered(ts);
                            case ABSENT -> new EffectOutcome.Refused("ABSENT");
                            case TOO_OLD -> new EffectOutcome.Refused("TOO_OLD");
                            case UNCONFIRMED -> new EffectOutcome.Unconfirmed();
                            case EXPIRED -> new EffectOutcome.Expired();
                            case REFUSED_BY_THE_PROOF -> new EffectOutcome.Refused("STOPPED");
                            case REFUSED_BY_SLACK -> new EffectOutcome.Refused("CANT_DELETE_MESSAGE");
                        });
        boolean asked =
                removal != Removal.TOO_OLD && removal != Removal.UNCONFIRMED && removal != Removal.REFUSED_BY_THE_PROOF;
        assertThat(slack.requests(SlackDm.DELETE)).isEqualTo(asked ? 1 : 0);
    }

    private ActionExecutor executor(MentorEffectProof runtime, SlackDm slack) {
        SlackHephaestusUiLinks links = mock();
        when(links.userSettingsUrl()).thenReturn("https://app.example.test/settings");
        when(links.conversationUrl(any())).thenReturn("https://app.example.test/w/ase/conversation");
        var mapper = context.getBean(ObjectMapper.class);
        return ActionTestSupport.withAdapter(
                context,
                new MentorSlackEffectAdapter(
                        provider(slack.messages()),
                        provider(links),
                        provider(runtime),
                        linkHosts,
                        workspaces,
                        mapper,
                        Clock.systemUTC(),
                        transactions));
    }

    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock();
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    private long epoch(UUID action) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT lease_epoch FROM agent_action WHERE id = ?", Long.class, action));
    }

    private void workspace() {
        // Its slug is reserved on insert, so the row is added once rather than upserted.
        Long existing = jdbc.queryForObject("SELECT count(*) FROM workspace WHERE id = ?", Long.class, WORKSPACE);
        if (existing == null || existing == 0) jdbc.update("""
                    INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                    VALUES (?, 'mentor-settlement', 'Mentor settlement', 'mentor-settlement', 'ORG', 'ACTIVE')
                    """, WORKSPACE);
    }
}

package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.ai.budgets.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.ReadVersions;
import de.tum.cit.aet.hephaestus.context.evidence.StepDetails;
import de.tum.cit.aet.hephaestus.learning.version.RuntimePackages;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.runs.job.ReviewMethodVerifier;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class ReviewOperationsTest {
    private static final ItemRef ITEM = new ItemRef(5, 6, new ItemKind("github.pull_request"), null);

    private final RunAuthority authority = mock(RunAuthority.class);
    private final ReviewRequestTransactions transactions = mock(ReviewRequestTransactions.class);
    private final PinnedEvidence evidence = mock(PinnedEvidence.class);
    private final StepDetails details = mock(StepDetails.class);
    private final RunHistory history = mock(RunHistory.class);
    private final RunOutcomes outcomes = mock(RunOutcomes.class);
    private final ReviewOperations operations = new ReviewOperations(
            authority,
            transactions,
            mock(RuntimePackages.class),
            evidence,
            details,
            outcomes,
            mock(RunResults.class),
            mock(RuntimePayments.class),
            mock(ReviewMemberAiPolicy.class),
            mock(ReviewMethodVerifier.class),
            history,
            mock(AccountIdentityQuery.class),
            new RunSections(List.of()),
            mock(WorkflowMoments.class));
    private final JsonNode pin = RuntimeProtocol.object().put("revision", "1");
    private static final String STEP = "b".repeat(64);
    private final UUID source = UUID.randomUUID();
    private final String text = "a".repeat(524_287) + "\uD83D\uDE00" + "end";
    private final Review review = Review.builder()
            .workspaceId(5)
            .id(UUID.randomUUID())
            .audience(ReviewAudience.OPERATIONAL)
            .kind(ReviewKind.TRIAL)
            .origin(ReviewOrigin.TRIAL)
            .orderedAt(Instant.EPOCH)
            .requestedById(8L)
            .checks(checks())
            .runtimePin(pin)
            .status(ReviewStatus.RUNNING)
            .build();
    private ReviewRun run =
            new ReviewRun(5, review.getId(), RuntimeProtocol.object(), RuntimeProtocol.object(), null, Instant.EPOCH);

    @Test
    void onlyATrialReadsWithTheRequestersAccessInAnOperationalReview() {
        var locked = new RunAuthority.Locked(
                review, run, ITEM, Set.of(), List.of(), List.of(), Map.of(), Set.of(), _ -> false);
        assertThat(locked.access().accountId()).isEqualTo(8);
        review.setKind(ReviewKind.ITEM);
        review.setOrigin(ReviewOrigin.REQUEST);
        assertThat(locked.binding().principal()).isEqualTo("account:8");
        assertThat(RuntimeBinding.access(review, "review", review.getId()).accountId())
                .isZero();
        assertThat(locked.access().accountId()).isZero();
        review.setOrigin(ReviewOrigin.EVENT);
        review.setRequestedById(null);
        assertThat(locked.access().accountId()).isZero();
    }

    @Test
    void comparesOnlyBeforeAdmissionAndRetriesIfThePersonBecomesEligibleWhileVerifying() {
        review.setKind(ReviewKind.ITEM);
        var target = new ReviewTarget(run, 3, 4, 6, 8L, "AUTHOR");
        var version = new ItemVersion("1", "base");
        var assignment = mock(ReviewAssignmentSnapshot.class);
        when(assignment.version()).thenReturn(version);
        var assignments = Map.of(3L, assignment);
        var withheld = new RunAuthority.Locked(
                review, run, ITEM, Set.of(), List.of(), List.of(target), assignments, Set.of(), item -> item == 8L);
        var admitted = new RunAuthority.Locked(
                review, run, ITEM, Set.of(), List.of(), List.of(target), assignments, Set.of(), _ -> false);
        var locks = List.of(withheld, admitted, admitted, admitted).iterator();
        when(authority.held(eq(5L), eq(run.getRunId()), any()))
                .thenAnswer(i ->
                        i.<Function<RunAuthority.Locked, Object>>getArgument(2).apply(locks.next()));
        when(evidence.permits(admitted.access(), review.getId(), run.getRunId(), pin))
                .thenReturn(true);
        var body = (ObjectNode) JsonMapper.builder().build().readTree("""
                {"kind":"check","coverage":[{"step":"judge","receipts":[],"read":[],"presented":[],"omitted":[]}],
                 "judgment":{"outcome":"MET","summary":"Confirmed","evidence":[{"kind":"observed","statement":"Exact",
                 "quotes":[{"source":"a","revision":"1","from":1,"to":1,"quote":"exact"}]}]}}
                """);
        body.put("review", review.getId().toString())
                .put("run", run.getRunId().toString())
                .put("target", target.getId().toString());
        body.set("version", run.getVersion());
        body.set("pin", pin);
        var reads = new PinnedEvidence.Reads(Set.of(UUID.randomUUID()), Set.of());
        when(evidence.verified(admitted.access(), review.getId(), run.getRunId(), body))
                .thenReturn(Optional.of(new PinnedEvidence.Verified(Map.of(), List.of(), List.of(), reads)));
        var check = new ReadVersions.Check(
                RuntimeBinding.access(review, "review", review.getId()), reads.checkId(), 6, version);
        ScopedValue<Boolean> prepared = ScopedValue.newInstance();
        when(evidence.prepareAdmission(check, reads.receipts())).thenReturn(ScopedValue.where(prepared, true));
        when(outcomes.close(eq(admitted), eq(body), any())).thenAnswer(call -> {
            assertThat(prepared.isBound()).isTrue();
            return body;
        });
        assertThatThrownBy(() -> operations.invoke(admitted.binding(), "close", body))
                .isInstanceOf(IllegalStateException.class);
        verify(outcomes, never()).close(any(), any(), any());
        assertThat(operations.invoke(admitted.binding(), "close", body)).isEqualTo(body);
        verify(evidence).prepareAdmission(check, reads.receipts());
    }

    private JsonNode checks() {
        var checks = RuntimeProtocol.object();
        checks.putObject("experiment")
                .put("sourceRun", source.toString())
                .putObject("originalOutput")
                .put("id", STEP)
                .put("digest", CanonicalDigest.sha256Hex(text));
        return checks;
    }

    private JsonNode invoke(boolean permitted, String op, JsonNode body) {
        var locked = new RunAuthority.Locked(
                review, run, ITEM, Set.of(), List.of(), List.of(), Map.of(), Set.of(), _ -> false);
        when(authority.held(eq(5L), eq(run.getRunId()), any()))
                .thenAnswer(i ->
                        i.<Function<RunAuthority.Locked, Object>>getArgument(2).apply(locked));
        when(evidence.permits(locked.access(), review.getId(), run.getRunId(), pin))
                .thenReturn(permitted);
        return operations.invoke(locked.binding(), op, body);
    }

    @Test
    void shouldReadOnlyForTheCauseAndPinOfTheActiveRun() {
        var body = RuntimeProtocol.object();
        body.putObject("owner").put("kind", "run").put("id", run.getRunId().toString());
        body.set("pin", pin);
        var input = body.putObject("input").put("item", "7");
        body.set("cause", RuntimeStartBody.cause(review).put("id", "other"));
        assertThatThrownBy(() -> invoke(true, "open", body)).hasMessage("denied");
        verify(evidence, never()).read(any(), any(), any(), any(), any(), any());

        body.set("cause", RuntimeStartBody.cause(review));
        var answer = RuntimeProtocol.object().put("state", "opened");
        when(evidence.read(any(), eq(review.getId()), eq(run.getRunId()), eq("open"), eq(pin), eq(input)))
                .thenReturn(answer)
                .thenAnswer(call -> {
                    review.requestCancel();
                    return answer;
                });
        assertThat(invoke(true, "open", body)).isEqualTo(answer);
        assertThatThrownBy(() -> invoke(true, "open", body)).hasMessage("stale");
    }

    private static ObjectNode step(String id) {
        return RuntimeProtocol.object().put("op", "step").put("id", id);
    }

    @Test
    void shouldReturnTheNamedStepInPartsWithoutSplittingACharacter() {
        when(history.stepForRun(any(), eq(source), eq(STEP))).thenReturn(new RunDetailDTO("available", text));
        var first = invoke(true, "context", step(STEP)).required("value");
        assertThat(first.path("text").asString()).hasSize(524_287);
        var next = invoke(
                        true,
                        "context",
                        step(STEP).put("cursor", first.path("cursor").asString()))
                .required("value");
        assertThat(first.path("text").asString() + next.path("text").asString()).isEqualTo(text);
        assertThat(next.has("cursor")).isFalse();
    }

    @Test
    void shouldRefuseEveryStepThatTheTrialDoesNotName() {
        assertThatThrownBy(() -> invoke(true, "context", step("a".repeat(64)))).hasMessage("denied");
        assertThatThrownBy(() -> invoke(false, "context", step(STEP))).hasMessage("denied");
        verifyNoInteractions(history);
        when(history.stepForRun(any(), eq(source), eq(STEP))).thenReturn(new RunDetailDTO("expired", null));
        assertThat(invoke(true, "context", step(STEP)))
                .isEqualTo(RuntimeProtocol.object().put("state", "expired"));
    }

    private ReviewRun continuing(UUID earlier) {
        return new ReviewRun(
                5, review.getId(), RuntimeProtocol.object(), RuntimeProtocol.object(), earlier, Instant.EPOCH);
    }

    private static ObjectNode earlier(String id) {
        return RuntimeProtocol.object().put("op", "earlier").put("id", id);
    }

    private static final JsonNode UNAVAILABLE = RuntimeProtocol.object().put("state", "unavailable");

    @Test
    void shouldReadOnlyTheRunThatItContinuesAndOnlyWhileThatRunMayReadItsSource() {
        assertThatThrownBy(() -> invoke(true, "context", earlier(STEP))).hasMessage("denied");

        run = continuing(source);
        when(history.finishedStep(5, source, ReviewAudience.OPERATIONAL, STEP)).thenReturn(Optional.empty());
        assertThat(invoke(true, "context", earlier(STEP))).isEqualTo(UNAVAILABLE);
        verify(details, never()).detail(any(), any(), any(), any(), any(), any(), anyLong());

        var before = UUID.randomUUID();
        var access = RuntimeBinding.access(review, "run", source);
        var step = new RunHistory.KeptStep(before, source, access, pin, "d".repeat(64));
        when(history.finishedStep(5, source, ReviewAudience.OPERATIONAL, STEP)).thenReturn(Optional.of(step));
        when(details.detail(access, before, source, pin, STEP, "d".repeat(64), access.accountId()))
                .thenReturn(new StepDetails.Detail("available", text));
        var first = invoke(true, "context", earlier(STEP)).required("value");
        var next = invoke(
                        true,
                        "context",
                        earlier(STEP).put("cursor", first.path("cursor").asString()))
                .required("value");
        assertThat(first.path("text").asString() + next.path("text").asString()).isEqualTo(text);

        // The source closes while the bucket answers.
        when(history.finishedStep(5, source, ReviewAudience.OPERATIONAL, STEP))
                .thenReturn(Optional.of(step))
                .thenReturn(Optional.empty());
        assertThat(invoke(true, "context", earlier(STEP))).isEqualTo(UNAVAILABLE);

        when(history.finishedStep(5, source, ReviewAudience.OPERATIONAL, STEP)).thenReturn(Optional.of(step));
        when(details.detail(access, before, source, pin, STEP, "d".repeat(64), access.accountId()))
                .thenReturn(new StepDetails.Detail("expired", null));
        assertThat(invoke(true, "context", earlier(STEP)))
                .isEqualTo(RuntimeProtocol.object().put("state", "expired"));
    }

    @Test
    void shouldKeepATextForThePeopleOfTheEarlierTextsThatItContinues() {
        var part = RuntimeProtocol.object()
                .put("id", STEP)
                .put("digest", "c".repeat(64))
                .put("part", 1)
                .put("parts", 1)
                .put("text", "one");
        part.putArray("continued").add("e".repeat(64));
        assertThatThrownBy(() -> invoke(true, "detail", part)).hasMessage("denied");
        run = continuing(source);
        assertThatThrownBy(() -> invoke(true, "detail", part.deepCopy().put("continued", "e")))
                .hasMessage("invalid");
        invoke(true, "detail", part);
        verify(details)
                .keepDetail(
                        any(),
                        eq(review.getId()),
                        eq(run.getRunId()),
                        eq(pin),
                        eq(new StepDetails.DetailPart(STEP, "c".repeat(64), 1, 1, "one")),
                        eq(List.of(new StepDetails.KeptDetail(source, "e".repeat(64)))));
    }

    @Test
    void shouldKeepAWellFormedPartOnlyWhileTheRunIsActive() {
        var body = RuntimeProtocol.object()
                .put("id", STEP)
                .put("digest", "c".repeat(64))
                .put("part", 1)
                .put("parts", 2)
                .put("text", "one");
        for (var bad : List.of(
                body.deepCopy().put("text", ""),
                body.deepCopy().put("part", 3),
                body.deepCopy().put("parts", 65),
                body.deepCopy().put("id", "x"),
                body.deepCopy().put("extra", 1)))
            assertThatThrownBy(() -> invoke(true, "detail", bad)).hasMessage("invalid");
        assertThat(invoke(true, "detail", body).path("id").asString()).isEqualTo(STEP);
        verify(details)
                .keepDetail(
                        any(),
                        eq(review.getId()),
                        eq(run.getRunId()),
                        eq(pin),
                        eq(new StepDetails.DetailPart(STEP, "c".repeat(64), 1, 2, "one")),
                        eq(List.of()));
        review.requestCancel();
        assertThatThrownBy(() -> invoke(true, "detail", body)).hasMessage("stale");
    }

    /**
     * A paused channel, a new credential, a consent that ended and an erasure each end the permission of the source. The
     * engine cannot tell the reason any more, so the refused call stores it.
     */
    @Test
    void shouldEndTheRunAsWithheldWhenThePermissionOfItsSourceEndsWhileTheAnswerIsChecked() {
        var target = new ReviewTarget(run, 3, 4, 6, null, null);
        var locked = new RunAuthority.Locked(
                review, run, ITEM, Set.of(), List.of(), List.of(target), Map.of(), Set.of(), _ -> false);
        when(authority.held(eq(5L), eq(run.getRunId()), any()))
                .thenAnswer(i ->
                        i.<Function<RunAuthority.Locked, Object>>getArgument(2).apply(locked));
        var body = RuntimeProtocol.object()
                .put("review", review.getId().toString())
                .put("run", run.getRunId().toString())
                .put("target", target.getId().toString())
                .put("kind", "unchecked")
                .put("reason", "STOPPED");
        body.set("version", run.getVersion());
        body.set("pin", pin);
        var coverage = body.putArray("coverage").addObject().put("step", "end");
        for (var key : List.of("receipts", "read", "presented", "omitted")) coverage.putArray(key);

        when(evidence.permits(locked.access(), review.getId(), run.getRunId(), pin))
                .thenReturn(true, false);
        when(transactions.writeOfWorkspace(eq(5L), any()))
                .thenAnswer(i -> i.<Supplier<Object>>getArgument(1).get());
        try (var logged = new LogCapture(ReviewOperations.class)) {
            assertThatThrownBy(() -> operations.invoke(locked.binding(), "close", body))
                    .hasMessage("denied");
            assertThat(logged.events("runtime.access.ended"))
                    .singleElement()
                    .satisfies(event -> assertThat(event)
                            .containsEntry("runtime.run", run.getRunId().toString())
                            .containsEntry("runtime.reason", "WITHHELD"));
        }
        verify(evidence, times(2)).permits(locked.access(), review.getId(), run.getRunId(), pin);
        verify(outcomes, never()).close(any(), any(), any());
        verify(outcomes).fail(5, run.getRunId(), "WITHHELD");
    }

    @Test
    void shouldAcknowledgeAStoredResultAgainWithoutItsEvidenceAndRefuseAnotherOne() {
        var body = (ObjectNode) JsonMapper.builder().build().readTree("""
                {"scopes":[{"criterion":"clarity","complete":false,"notChecked":[{"reason":"INCOMPLETE"}]}],
                 "checks":[],"findings":[],
                 "coverage":[{"step":"check","receipts":[],"read":[],"presented":[],"omitted":[]}]}
                """);
        body.put("review", review.getId().toString()).put("run", run.getRunId().toString());
        body.set("pin", pin);
        // Nothing is stored yet, so the evidence has to prove it.
        assertThatThrownBy(() -> invoke(true, "result", body)).hasMessage("invalid");
        run.say(RuntimeProtocol.digest(body));

        assertThat(invoke(true, "result", body))
                .isEqualTo(RuntimeProtocol.object().put("recorded", true));
        assertThatThrownBy(() -> invoke(false, "result", body)).hasMessage("denied");
        var other = body.deepCopy();
        ((ObjectNode) other.at("/scopes/0/notChecked/0")).put("reason", "UNAVAILABLE");
        assertThatThrownBy(() -> invoke(true, "result", other)).hasMessage("conflict");
        verify(evidence).verifiedResult(any(), any(), any(), any());
    }
}

package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.McpWorkspaceDirectory;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess.Reviewed;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.StepDetails;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class RunHistory {
    private final ReviewRequestTransactions transactions;
    private final ReviewRunRepository runs;
    private final ReviewTargetRepository targets;
    private final RunHistoryRepository history;
    private final StandingWorkspaceAccess access;
    private final McpWorkspaceDirectory memberships;
    private final SavedTrialInputs trials;
    private final WorkReadAccess work;
    private final StepDetails details;
    private final ResultRepository results;
    private final EvidenceAuthorization authorization;
    private final RunReaders readers;

    public record Reader(
            long workspace, long account, @Nullable UUID ownReview, BooleanSupplier trialAccess) {}

    public record Summary(List<RunOutcomeDTO> outcomes, List<RunSummaryDTO> runs) {}

    public OffsetPageDTO<RunSummaryDTO> list(long workspace, long account, @Nullable UUID review, int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw new InvalidInputException("Choose a page of 1 to 100 runs.");
        return transactions.readOfWorkspace(workspace, () -> {
            if (!memberships.hasAdminMembership(account, workspace)) throw RunReaders.missing();
            long count = history.countVisible(workspace, account, review);
            var rows = history.page(workspace, account, review, size, (long) page * size, new UUID[0]);
            return new OffsetPageDTO<>(rows, page, size, count, Math.toIntExact(Math.ceilDiv(count, size)));
        });
    }

    /** The review already passed the page's audience check. Never expose a person's observations here. */
    public Summary summary(Review review, long account) {
        long workspace = review.getWorkspaceId();
        if (review.getAudience() != ReviewAudience.OPERATIONAL
                || !memberships.hasAdminMembership(account, workspace)
                || (review.getKind() == ReviewKind.TRIAL
                        && (!Objects.equals(review.getRequestedById(), account) || !trials.available(review))))
            return new Summary(List.of(), List.of());
        return transactions.readOfWorkspace(workspace, () -> {
            var id = review.getId();
            var rows = history.page(workspace, account, id, 100, 0, new UUID[0]);
            if (rows.isEmpty() || !reads(review, account)) return new Summary(List.of(), List.of());
            return new Summary(history.outcomes(workspace, id, null), rows);
        });
    }

    private boolean reads(Review review, long account) {
        var asked = Set.of(Reviewed.of(review));
        return work.readable(review.getWorkspaceId(), asked, account).containsAll(asked);
    }

    /** The owner trace supplies only the practices and results visible to this reader. A shared run stays closed. */
    public Summary ownSummary(Review review, long account, Set<Long> named, Set<UUID> visibleResults) {
        long ws = review.getWorkspaceId();
        if (review.getAudience() != ReviewAudience.PERSONAL || named.isEmpty() || !access.isMember(ws, account))
            return new Summary(List.of(), List.of());
        return transactions.readOfWorkspace(ws, () -> {
            var id = review.getId();
            var selected = targets.findByWorkspaceIdAndReviewIdOrderById(ws, id);
            if (selected.isEmpty() || !reads(review, account)) return new Summary(List.of(), List.of());
            var owned = RunReaders.ownedRuns(selected, account, named);
            var outcomes = history.outcomes(ws, id, account).stream()
                    .filter(row -> named.contains(row.practiceId()))
                    .filter(row -> row.resultId() == null || visibleResults.contains(row.resultId()))
                    .toList();
            var rows = history.page(ws, account, id, Integer.MAX_VALUE, 0, owned.toArray(UUID[]::new)).stream()
                    .filter(row -> owned.contains(row.run()))
                    .toList();
            return new Summary(outcomes, rows);
        });
    }

    public CursorPageDTO<RunEventDTO> events(Reader reader, UUID run, @Nullable String cursor, int size) {
        if (size < 1 || size > 100 || (cursor != null && !cursor.matches("[0-9]{1,18}")))
            throw new InvalidInputException("Choose a valid event position and a page of 1 to 100 events.");
        long after = cursor == null ? 0 : Long.parseLong(cursor);
        return transactions.writeOfWorkspace(reader.workspace(), () -> {
            var review = readers.require(reader, run);
            if (!readers.availability(reader, run, review).equals("available")) throw RunReaders.missing();
            var rows = history.events(reader.workspace(), run, after, size + 1);
            var calls = rows.stream()
                    .limit(size)
                    .flatMap(row -> row.getEvent().at("/progress/calls").valueStream())
                    .map(n -> n.asString())
                    .distinct()
                    .toList();
            var attempts =
                    calls.isEmpty() ? List.<RunAttemptDTO>of() : history.attempts(reader.workspace(), run, calls);
            var content = rows.stream()
                    .limit(size)
                    .map(row -> RunEventDTO.of(row, attempts))
                    .toList();
            return new CursorPageDTO<>(
                    content,
                    rows.size() > size ? Long.toString(content.getLast().position()) : null);
        });
    }

    public List<ReviewCallDTO> calls(Reader reader, UUID review) {
        return transactions.writeOfWorkspace(reader.workspace(), () -> {
            var rows = history.calls(reader.workspace(), review, null);
            var available = new HashMap<UUID, Boolean>();
            return rows.stream()
                    .map(row -> {
                        boolean kept = available.computeIfAbsent(
                                row.run(),
                                run -> readers.availability(reader, run, readers.require(reader, run))
                                        .equals("available"));
                        return row.row(content(row, kept));
                    })
                    .toList();
        });
    }

    private static ReviewCallDTO.ContentState content(RunCall row, boolean available) {
        if (!available) return ReviewCallDTO.ContentState.HIDDEN;
        return row.detail() == null ? ReviewCallDTO.ContentState.DELETED : ReviewCallDTO.ContentState.KEPT;
    }

    /** The step can span many attempts. Open its trace separately, under the step's own access check. */
    public Optional<ReviewCallDetailDTO> call(Reader reader, UUID review, UUID id) {
        return transactions.writeOfWorkspace(
                reader.workspace(),
                () -> history.calls(reader.workspace(), review, id).stream()
                        .findFirst()
                        .map(row -> {
                            var owner = readers.require(reader, row.run());
                            var state = content(
                                    row,
                                    readers.availability(reader, row.run(), owner)
                                            .equals("available"));
                            var link = state == ReviewCallDTO.ContentState.KEPT
                                    ? RuntimeProtocol.object()
                                            .put("run", row.run().toString())
                                            .put("detailId", row.detail())
                                    : null;
                            return new ReviewCallDetailDTO(
                                    row.row(state), null, List.of(), link, List.of(), List.of(), null, List.of(), null);
                        }));
    }

    private record Reference(
            UUID review,
            PinnedSources.Access access,
            @Nullable JsonNode pin,
            String state,
            String digest,
            boolean failed) {}

    private Reference reference(Reader reader, UUID run, String id) {
        return transactions.writeOfWorkspace(reader.workspace(), () -> {
            var review = readers.require(reader, run);
            var access = RuntimeBinding.of(review, run).access("run", run).forCase(review.getSavedCaseId());
            var pin = review.getRuntimePin();
            var state = readers.availability(reader, run, review);
            // Expiry and erasure also remove the events, so the step can no longer be looked up.
            if (!state.equals("available")) return new Reference(review.getId(), access, pin, state, "", false);
            var event = runs.step(reader.workspace(), run, id).orElseThrow(RunReaders::missing);
            var ref = event.getEvent().at("/progress/detail");
            if (!id.equals(ref.path("id").asString(""))) throw RunReaders.missing();
            return new Reference(
                    review.getId(),
                    access,
                    pin,
                    state,
                    RuntimeProtocol.text(ref, "digest"),
                    "failed".equals(event.getEvent().at("/progress/state").asString("")));
        });
    }

    public RunDetailDTO step(Reader reader, UUID run, String id) {
        if (!id.matches("[0-9a-f]{64}")) throw new InvalidInputException("Use the detail ID of a step.");
        var ref = reference(reader, run, id);
        var pin = ref.pin();
        if (pin == null || !ref.state().equals("available")) return new RunDetailDTO(ref.state(), null);
        StepDetails.Detail detail;
        try {
            detail = details.detail(ref.access(), ref.review(), run, pin, id, ref.digest());
        } catch (IllegalStateException unreadable) {
            return unavailable();
        }
        // The reader can lose access while the bucket answers.
        if (!ref.equals(reference(reader, run, id))) return unavailable();
        var text = detail.text();
        return new RunDetailDTO(detail.state(), text, text != null && ref.failed() ? RunFailureDTO.from(text) : null);
    }

    /** The kept text of a finished step, with the access of the run that wrote it. */
    record KeptStep(UUID review, UUID run, PinnedSources.Access access, JsonNode pin, String digest) {}

    /**
     * A finished step of a run that another run continues. Empty when its copy of the work ended or when that run could
     * not read it now. The caller holds the transaction of the workspace.
     */
    Optional<KeptStep> finishedStep(long workspace, UUID run, ReviewAudience audience, String id) {
        var review = readers.find(workspace, run).orElse(null);
        if (review == null || review.getAudience() != audience) return Optional.empty();
        var pin = review.getRuntimePin();
        if (pin == null) return Optional.empty();
        var access = RuntimeBinding.of(review, run).access("run", run);
        if (!readers.permits(review, run)) return Optional.empty();
        return runs.step(workspace, run, id)
                .map(event -> event.getEvent().path("progress"))
                .filter(progress -> "finished".equals(progress.path("state").asString("")))
                .map(progress -> new KeptStep(
                        review.getId(), run, access, pin, RuntimeProtocol.text(progress.path("detail"), "digest")));
    }

    private static RunDetailDTO unavailable() {
        return new RunDetailDTO("unavailable", null);
    }

    public RunDetailDTO evidence(Reader reader, UUID run, UUID target) {
        return transactions.writeOfWorkspace(reader.workspace(), () -> {
            var review = readers.require(reader, run);
            var state = readers.availability(reader, run, review);
            if (!state.equals("available")) return new RunDetailDTO(state, null);
            var closure = history.closure(reader.workspace(), run, target).orElseThrow(RunReaders::missing);
            var resultId = closure.resultId();
            if (resultId != null
                    && results.findForStaff(resultId, reader.workspace())
                            .filter(result -> result.getReviewId().equals(review.getId()))
                            .filter(result -> authorization.permits(
                                    reader.workspace(), result, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                            .isEmpty()) return unavailable();
            return new RunDetailDTO("available", closure.content());
        });
    }
}

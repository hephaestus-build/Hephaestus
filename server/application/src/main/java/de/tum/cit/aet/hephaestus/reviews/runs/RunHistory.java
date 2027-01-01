package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpWorkspaceDirectory;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.context.evidence.StepDetails;
import de.tum.cit.aet.hephaestus.context.evidence.UnreadEvidence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.ReviewCallDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.ReviewCallDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class RunHistory {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ReviewRequestTransactions transactions;
    private final ReviewRunRepository runs;
    private final RunHistoryRepository history;
    private final McpWorkspaceDirectory memberships;
    private final StepDetails details;
    private final CheckRepository checks;
    private final EvidenceAuthorization authorization;
    private final RunReaders readers;
    private final UnreadEvidence unreadEvidence;

    /** @param act the request of the person. A run that reads for a person has none, and then only its own read works. */
    public record Reader(
            long workspace,
            long account,
            @Nullable PersonAct act,
            @Nullable UUID ownReview,
            BooleanSupplier trialAccess) {
        public static Reader of(long workspace, PersonAct act, @Nullable UUID ownReview, BooleanSupplier trialAccess) {
            return new Reader(workspace, act.requireSelf(), act, ownReview, trialAccess);
        }
    }

    public OffsetPageDTO<RunSummaryDTO> list(long workspace, long account, @Nullable UUID review, int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw new InvalidInputException("Choose a page of 1 to 100 runs.");
        return transactions.readOfWorkspace(workspace, () -> {
            if (!memberships.hasAdminMembership(account, workspace)) throw RunReaders.missing();
            long count = history.countVisible(workspace, account, review);
            var rows = history.page(workspace, account, review, size, (long) page * size, new UUID[0]);
            return new OffsetPageDTO<>(rows, page, size, count, Math.toIntExact(Math.ceilDiv(count, size)));
        });
    }

    public CursorPageDTO<RunEventDTO> events(Reader reader, UUID run, @Nullable String cursor, int size) {
        if (size < 1 || size > 100 || (cursor != null && !cursor.matches("[0-9]{1,18}")))
            throw new InvalidInputException("Choose a valid event position and a page of 1 to 100 events.");
        long after = cursor == null ? 0 : Long.parseLong(cursor);
        readers.requireOpen(reader, run);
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
        var rows = transactions.writeOfWorkspace(
                reader.workspace(), () -> history.calls(reader.workspace(), review, null));
        if (rows.isEmpty()) return List.of();
        // The runs of a review share its work.
        boolean open = readers.opens(reader, rows.getFirst().run());
        return transactions.writeOfWorkspace(reader.workspace(), () -> {
            var available = new HashMap<UUID, Boolean>();
            return rows.stream()
                    .map(row -> {
                        boolean kept = available.computeIfAbsent(
                                row.run(),
                                run -> readers.availability(reader, run, readers.require(reader, run))
                                        .equals("available"));
                        return row.row(content(row, open && kept));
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
        var found = transactions.writeOfWorkspace(
                reader.workspace(),
                () -> history.calls(reader.workspace(), review, id).stream().findFirst());
        return found.map(row -> {
            boolean open = readers.opens(reader, row.run());
            var state = transactions.writeOfWorkspace(reader.workspace(), () -> {
                var owner = readers.require(reader, row.run());
                return content(
                        row,
                        open && readers.availability(reader, row.run(), owner).equals("available"));
            });
            var link = state == ReviewCallDTO.ContentState.KEPT
                    ? RuntimeProtocol.object().put("run", row.run().toString()).put("detailId", row.detail())
                    : null;
            return new ReviewCallDetailDTO(
                    row.row(state), null, List.of(), link, List.of(), List.of(), null, List.of(), null);
        });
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
            var access = RuntimeBinding.access(review, "run", run).forCase(review.getSavedCaseId());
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
        readers.requireOpen(reader, run);
        var step = read(reader, run, id, reader.ownReview() == null);
        // The person can lose the work in its tool while the bucket answers.
        if (step.value() != null) readers.requireOpen(reader, run);
        return step;
    }

    /**
     * A step for a run or a session that works for a person. No request of that person is there, so only their stored
     * access decides. Never give the answer to a person.
     */
    RunDetailDTO stepForRun(Reader reader, UUID run, String id) {
        return read(reader, run, id, false);
    }

    private RunDetailDTO read(Reader reader, UUID run, String id, boolean staff) {
        var ref = reference(reader, run, id);
        var pin = ref.pin();
        if (pin == null || !ref.state().equals("available")) return new RunDetailDTO(ref.state(), null);
        StepDetails.Detail detail;
        var unread = List.<RunUnreadDTO>of();
        try {
            detail = details.detail(ref.access(), ref.review(), run, pin, id, ref.digest(), reader.account());
            var scope = staff && detail.text() != null ? scope(detail.text()) : null;
            if (scope != null)
                unread = unreadEvidence.unread(ref.access(), ref.review(), run, pin, scope).stream()
                        .map(work -> new RunUnreadDTO(work.reference(), work.reason()))
                        .toList();
        } catch (IllegalStateException | SecurityException unreadable) {
            return unavailable();
        }
        // The reader can lose access while the bucket answers.
        if (!ref.equals(reference(reader, run, id))) return unavailable();
        var text = detail.text();
        return new RunDetailDTO(
                detail.state(),
                text,
                text != null && ref.failed() ? RunFailureDTO.from(text) : null,
                unread.isEmpty() ? null : unread);
    }

    /** The part of the work that the step read, or null for another kind of step. */
    private static @Nullable String scope(String step) {
        try {
            var kept = JSON.readTree(step);
            return "read".equals(kept.path("kind").asString(""))
                    ? kept.at("/input/part").asString(null)
                    : null;
        } catch (JacksonException text) {
            // The step of a log keeps plain words.
            return null;
        }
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
        var access = RuntimeBinding.access(review, "run", run);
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
        readers.requireOpen(reader, run);
        return transactions.writeOfWorkspace(reader.workspace(), () -> {
            var review = readers.require(reader, run);
            var state = readers.availability(reader, run, review);
            if (!state.equals("available")) return new RunDetailDTO(state, null);
            var closure = history.closure(reader.workspace(), run, target).orElseThrow(RunReaders::missing);
            var checkId = closure.checkId();
            if (checkId != null
                    && checks.findForStaff(checkId, reader.workspace())
                            .filter(check -> check.getReviewId().equals(review.getId()))
                            .filter(check -> authorization.permits(
                                    reader.workspace(), check, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                            .isEmpty()) return unavailable();
            return new RunDetailDTO("available", closure.content());
        });
    }
}

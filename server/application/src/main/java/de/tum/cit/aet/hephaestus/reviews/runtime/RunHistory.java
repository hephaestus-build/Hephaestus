package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.McpWorkspaceDirectory;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class RunHistory {
    private final ReviewRequestTransactions transactions;
    private final ReviewRunRepository runs;
    private final ReviewTargetRepository targets;
    private final RunHistoryRepository history;
    private final ReviewRepository reviews;
    private final StandingWorkspaceAccess access;
    private final McpWorkspaceDirectory memberships;
    private final ReviewLiveQueryService live;
    private final SavedTrialInputs trials;
    private final WorkReadAccess work;
    private final PinnedEvidence evidence;
    private final ResultRepository results;
    private final EvidenceAuthorization authorization;
    private final ObjectProvider<RuntimeClient> clients;

    public record Reader(
            long workspace, long account, @Nullable UUID ownReview, BooleanSupplier trialAccess) {}

    public record Summary(List<RunOutcomeDTO> outcomes, List<RunSummaryDTO> runs) {}

    public OffsetPageDTO<RunSummaryDTO> list(long workspace, long account, @Nullable UUID review, int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw new InvalidInputException("Choose a page of 1 to 100 runs.");
        return transactions.readOfWorkspace(workspace, () -> {
            if (!memberships.hasAdminMembership(account, workspace)) throw missing();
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
            if (rows.isEmpty()
                    || !work.readable(workspace, Set.of(review.getItemId()), account)
                            .contains(review.getItemId())) return new Summary(List.of(), List.of());
            return new Summary(history.outcomes(workspace, id, null), rows);
        });
    }

    /** The owner trace supplies only the practices and results visible to this reader. A shared run stays closed. */
    public Summary ownSummary(Review review, long account, Set<Long> named, Set<UUID> visibleResults) {
        long ws = review.getWorkspaceId();
        if (review.getAudience() != ReviewAudience.PERSONAL || named.isEmpty() || !access.isMember(ws, account))
            return new Summary(List.of(), List.of());
        return transactions.readOfWorkspace(ws, () -> {
            var id = review.getId();
            var selected = targets.findByWorkspaceIdAndReviewIdOrderById(ws, id);
            if (selected.isEmpty()
                    || !work.readable(ws, Set.of(review.getItemId()), account).contains(review.getItemId()))
                return new Summary(List.of(), List.of());
            var owned = ownedRuns(selected, account, named);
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

    private static Set<UUID> ownedRuns(List<ReviewTarget> selected, long account, Set<Long> named) {
        var owned = new HashSet<UUID>();
        var shared = new HashSet<UUID>();
        for (var target : selected) {
            if (Objects.equals(target.getPerson(), account) && named.contains(target.getPracticeId()))
                owned.add(target.getRunId());
            else shared.add(target.getRunId());
        }
        owned.removeAll(shared);
        return owned;
    }

    public CursorPageDTO<RunEventDTO> events(Reader reader, UUID run, @Nullable String cursor, int size) {
        if (size < 1 || size > 100 || (cursor != null && !cursor.matches("[0-9]{1,18}")))
            throw new InvalidInputException("Choose a valid event position and a page of 1 to 100 events.");
        long after = cursor == null ? 0 : Long.parseLong(cursor);
        return transactions.writeOfWorkspace(reader.workspace(), () -> {
            var review = require(reader, run);
            if (!availability(reader, run, review).equals("available")) throw missing();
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
                                run -> availability(reader, run, require(reader, run))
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
                            var owner = require(reader, row.run());
                            var state = content(
                                    row, availability(reader, row.run(), owner).equals("available"));
                            var link = state == ReviewCallDTO.ContentState.KEPT
                                    ? RuntimeProtocol.object()
                                            .put("run", row.run().toString())
                                            .put("detailId", row.detail())
                                    : null;
                            return new ReviewCallDetailDTO(
                                    row.row(state), null, List.of(), link, List.of(), List.of(), null, List.of(), null);
                        }));
    }

    private Review require(Reader reader, UUID run) {
        long ws = reader.workspace();
        long account = reader.account();
        var id = runs.review(ws, run).orElseThrow(RunHistory::missing);
        var review = reviews.findByIdAndWorkspaceId(id, ws).orElseThrow(RunHistory::missing);
        var own = reader.ownReview();
        if (own != null) {
            if (!id.equals(own) || review.getAudience() != ReviewAudience.PERSONAL || !access.isMember(ws, account))
                throw missing();
            var named = live.requireOwn(ws, review.getItemId(), id, account).practices();
            // The step can contain inputs of sibling targets. Every target must belong to this reader.
            if (!ownedRuns(targets.findByWorkspaceIdAndReviewIdOrderById(ws, id), account, named)
                    .contains(run)) throw missing();
        } else {
            if (review.getAudience() != ReviewAudience.OPERATIONAL || !memberships.hasAdminMembership(account, ws))
                throw missing();
            if (review.getKind() == ReviewKind.TRIAL
                    && (!reader.trialAccess().getAsBoolean()
                            || !Objects.equals(review.getRequestedById(), account)
                            || !trials.available(review))) throw missing();
        }
        work.requireReadable(ws, Set.of(review.getItemId()), account);
        return review;
    }

    private String availability(Reader reader, UUID run, Review review) {
        var pin = review.getRuntimePin();
        if (pin == null) return "unavailable";
        return evidence.availability(
                RuntimeBinding.of(review, run).access("run", run).forCase(review.getSavedCaseId()),
                review.getId(),
                run,
                pin,
                reader.account());
    }

    private static EntityNotFoundException missing() {
        return new EntityNotFoundException("Run", "unavailable");
    }

    private record Reference(RuntimeBinding binding, String state, String digest, boolean failed) {}

    private Reference reference(Reader reader, UUID run, String id) {
        return transactions.writeOfWorkspace(reader.workspace(), () -> {
            var review = require(reader, run);
            var event = runs.step(reader.workspace(), run, id).orElseThrow(RunHistory::missing);
            var ref = event.getEvent().at("/progress/detail");
            if (!id.equals(ref.path("id").asString(""))) throw missing();
            return new Reference(
                    RuntimeBinding.of(review, run),
                    availability(reader, run, review),
                    RuntimeProtocol.text(ref, "digest"),
                    "failed".equals(event.getEvent().at("/progress/state").asString("")));
        });
    }

    public RunDetailDTO step(Reader reader, UUID run, String id) {
        if (!id.matches("[0-9a-f]{64}")) throw new InvalidInputException("Use the detail ID of a step.");
        var ref = reference(reader, run, id);
        if (!ref.state().equals("available")) return new RunDetailDTO(ref.state(), null);
        var client = clients.getIfAvailable();
        if (client == null) return unavailable();
        var body = RuntimeProtocol.object().put("op", "detail").put("id", id).put("digest", ref.digest());
        body.putObject("owner").put("kind", "run").put("id", run.toString());
        var binding = ref.binding();
        JsonNode reply;
        try {
            reply = client.post(
                    "inspect",
                    reader.workspace(),
                    binding.owner(),
                    binding.principal(),
                    binding.generation(),
                    binding.audience(),
                    run + "/inspect/" + id,
                    body);
        } catch (RestClientException unavailable) {
            return unavailable();
        }
        var value = reply.path("value");
        if (!reply.path("ok").isBoolean()
                || !reply.path("ok").asBoolean()
                || !value.isString()
                || !CanonicalDigest.sha256Hex(value.asString()).equals(ref.digest())) return unavailable();
        var current = reference(reader, run, id);
        if (!ref.equals(current)) return unavailable();
        var text = value.asString();
        return new RunDetailDTO("available", text, ref.failed() ? RunFailureDTO.from(text) : null);
    }

    private static RunDetailDTO unavailable() {
        return new RunDetailDTO("unavailable", null);
    }

    public RunDetailDTO evidence(Reader reader, UUID run, UUID target) {
        return transactions.writeOfWorkspace(reader.workspace(), () -> {
            var review = require(reader, run);
            var closure = history.closure(reader.workspace(), run, target).orElseThrow(RunHistory::missing);
            var state = availability(reader, run, review);
            if (!state.equals("available")) return new RunDetailDTO(state, null);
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

package de.tum.cit.aet.hephaestus.reviews.review.schedule;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.version.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.TeamAudience;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.dto.CreateReviewBatchRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.dto.ReviewBatchDTO;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.dto.ReviewBatchSkipCountDTO;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.dto.UpdateReviewBatchStatusRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchPauseReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLister;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewBatchService {
    private final ReviewBatchRepository batches;
    private final ReviewBatchTargetRepository targets;
    private final ReviewBatchScopeQuery scope;
    private final ReviewBatchCostEstimator costs;
    private final ReviewBatchProperties properties;
    private final ReviewRepository reviews;
    private final ProductReferenceQuery references;
    private final ItemDescriptorRegistry catalog;
    private final List<ItemLister> listers;
    private final Clock clock;
    private final ConfigAuditPort audit;
    private final ReviewService reviewService;

    public ReviewBatch require(long ws, UUID id) {
        return batches.findByIdAndWorkspaceId(id, ws)
                .orElseThrow(() -> new EntityNotFoundException("Review batch", id.toString()));
    }

    @Transactional
    public ReviewBatchDTO create(WorkspaceContext context, UUID key, CreateReviewBatchRequestDTO request) {
        long accountId = SecurityUtils.getCurrentAccountId().orElseThrow();
        if (!batches.tryLockRequest(context.id(), key)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This estimate is in progress. Try again with the same key.");
        }
        // PostgreSQL rounds instants to microseconds. Compare the input before that conversion.
        String digest = new CanonicalDigest()
                .addNullable(request.itemKind())
                .addNullable(Objects.toString(request.from(), null))
                .addNullable(Objects.toString(request.to(), null))
                .addNullable(request.budgetUsd())
                .hex();
        var existing = batches.findByWorkspaceIdAndRequestKey(context.id(), key);
        if (existing.isPresent()) {
            var batch = existing.orElseThrow();
            if (!Objects.equals(batch.getRequestedByAccountId(), accountId)
                    || !digest.equals(batch.getRequestDigest())) {
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_CONTENT, "Use a new key for a different estimate.");
            }
            // The request is audited, but replay changes nothing. The recorder omits the unchanged update.
            var snapshot = ReviewBatchSnapshot.of(batch);
            audit.record(ConfigAuditEntry.updated(
                    ConfigAuditEntityType.REVIEW_BATCH, batch.getId(), context.id(), snapshot, snapshot));
            return estimate(batch, request, accountId);
        }
        var descriptor = requireKind(request.itemKind());
        // A scan enumerates its root through a lister. Graph members, such as a pull request's reviews, do not.
        if (listers.stream().anyMatch(lister -> lister.containerKind().equals(descriptor.kind())))
            throw new InvalidInputException("Request a repository review to review a repository.");
        validateWindow(request.from(), request.to());
        if (request.budgetUsd() != null)
            throw new InvalidInputException("A dated-work batch does not take a scan budget.");
        var selected =
                scope.select(context.id(), request.itemKind(), request.from(), request.to(), properties.maxItems() + 1);
        if (selected.size() > properties.maxItems())
            throw new InvalidInputException("The selected batch is too large.");
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var batch = ReviewBatch.builder()
                .requestKey(key)
                .requestDigest(digest)
                .id(UUID.randomUUID())
                .workspaceId(context.id())
                .kind(request.itemKind())
                .origin(ReviewBatchOrigin.BACKFILL)
                .fromAt(request.from())
                .toAt(request.to())
                .estimatedItems(selected.size())
                .estimatedCostUsd(costs.estimateTotalUsd(context.id(), request.itemKind(), selected.size()))
                .requestedByAccountId(accountId)
                .createdAt(now)
                .updatedAt(now)
                .build();
        batches.saveAndFlush(batch);
        freezeTargets(batch, selected);
        audit.record(ConfigAuditEntry.created(
                ConfigAuditEntityType.REVIEW_BATCH, batch.getId(), context.id(), ReviewBatchSnapshot.of(batch)));
        return estimate(batch, request, accountId);
    }

    /** Rebuild the creation answer from the frozen targets, even if an administrator has since started the batch. */
    private ReviewBatchDTO estimate(ReviewBatch batch, CreateReviewBatchRequestDTO request, long accountId) {
        var cost = batch.getEstimatedCostUsd();
        return new ReviewBatchDTO(
                batch.getId(),
                "0",
                batch.getKind(),
                batch.getOrigin(),
                null,
                request.from(),
                request.to(),
                ReviewBatchStatus.AWAITING_CONFIRMATION,
                null,
                null,
                batch.getEstimatedItems(),
                cost == null ? null : decimal(cost.setScale(4, RoundingMode.HALF_UP)),
                0,
                0,
                List.of(),
                0,
                references.accounts(batch.getWorkspaceId(), List.of(accountId)).get(accountId),
                null,
                batch.getCreatedAt(),
                null,
                null,
                EntityTagPrecondition.format("0"),
                List.of(),
                targetIds(batch));
    }

    /** A team's kind is never a batch's: its items are reviewed only for their team (ADR 0167 decision 1). */
    public ItemDescriptor requireKind(String kind) {
        if (new ItemKind(kind).isSubmittedWork()) throw new InvalidInputException("Choose a reviewable item kind.");
        return catalog.descriptorFor(new ItemKind(kind))
                .filter(ItemDescriptor::reviewable)
                .orElseThrow(() -> new InvalidInputException("Choose a reviewable item kind."));
    }

    private void validateWindow(@Nullable Instant from, @Nullable Instant to) {
        if (from == null
                || to == null
                || !from.isBefore(to)
                || Duration.between(from, to).compareTo(properties.maxWindow()) > 0)
            throw new InvalidInputException("Choose a valid review window within the batch limit.");
    }

    public void freezeTargets(ReviewBatch batch, List<Long> ids) {
        targets.saveAll(ids.stream()
                .map(id -> new ReviewBatchTarget(batch.getId(), id, batch.getWorkspaceId()))
                .toList());
    }

    @Transactional
    public ReviewBatchDTO updateStatus(
            WorkspaceContext context,
            UUID id,
            UpdateReviewBatchStatusRequestDTO request,
            @Nullable EntityTagPrecondition precondition) {
        var batch = require(context.id(), id);
        var ofBatch = reviews.findByWorkspaceIdAndBatchIdOrderByCreatedAtAsc(context.id(), id);
        // No batch holds a team review (ADR 0167 decision 1), so a batch that does reads as an unknown batch.
        if (!ofBatch.stream().allMatch(TeamAudience::shown))
            throw new EntityNotFoundException("Review batch", id.toString());
        checkVersion(batch.getVersion(), precondition);
        var before = ReviewBatchSnapshot.of(batch);
        var next = request.status();
        if (next != ReviewBatchStatus.RUNNING
                && next != ReviewBatchStatus.PAUSED
                && next != ReviewBatchStatus.CANCELLED)
            throw new InvalidInputException("Choose running, paused or cancelled.");
        if (batch.getStatus().isTerminal()) throw new ReviewBatchConflictException("This batch has ended.");
        if (next == ReviewBatchStatus.PAUSED || next == ReviewBatchStatus.CANCELLED) {
            for (var review : ofBatch) {
                if (review.getKind() == ReviewKind.SCAN && !review.getStatus().isTerminal()) {
                    if (next == ReviewBatchStatus.PAUSED)
                        batch.setCursorItemId(
                                targets.findByWorkspaceIdAndBatchIdOrderByItemIdAsc(context.id(), id).stream()
                                        .map(ReviewBatchTarget::getItemId)
                                        .filter(item -> item < review.getItemId())
                                        .max(Long::compareTo)
                                        .orElse(null));
                    reviewService.cancel(context.id(), review.getId());
                }
            }
        }
        switch (next) {
            case RUNNING -> {
                batch.resume();
                if (batch.getStartedAt() == null) batch.setStartedAt(clock.instant());
                batch.setConfirmedByAccountId(
                        SecurityUtils.getCurrentAccountId().orElseThrow());
            }
            case PAUSED -> batch.pause(ReviewBatchPauseReason.PAUSED_BY_ADMIN);
            case CANCELLED -> batch.cancel(clock.instant());
            default -> throw new InvalidInputException("Choose running, paused or cancelled.");
        }
        batch.setUpdatedAt(clock.instant());
        batches.saveAndFlush(batch);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.REVIEW_BATCH, id, context.id(), before, ReviewBatchSnapshot.of(batch)));
        return dto(batch);
    }

    @Transactional(readOnly = true)
    public Page<ReviewBatchDTO> list(WorkspaceContext context, @Nullable ReviewBatchOrigin origin, Pageable page) {
        return batches.pageOf(context.id(), origin, page).map(this::dto);
    }

    public ReviewBatchDTO dto(ReviewBatch batch) {
        var ids = Stream.of(batch.getRequestedByAccountId(), batch.getConfirmedByAccountId())
                .filter(Objects::nonNull)
                .toList();
        var people = references.accounts(batch.getWorkspaceId(), ids);
        var requestedBy = batch.getRequestedByAccountId();
        var confirmedBy = batch.getConfirmedByAccountId();
        return new ReviewBatchDTO(
                batch.getId(),
                Long.toString(batch.getVersion()),
                batch.getKind(),
                batch.getOrigin(),
                batch.getScheduleId(),
                batch.getFromAt(),
                batch.getToAt(),
                batch.getStatus(),
                batch.getPauseReason(),
                decimal(batch.getBudgetUsd()),
                batch.getEstimatedItems(),
                decimal(batch.getEstimatedCostUsd()),
                batch.getSubmittedCount(),
                batch.getSkippedCount(),
                batch.getSkipReasonCounts().entrySet().stream()
                        .sorted(Map.Entry.comparingByKey())
                        .map(entry -> new ReviewBatchSkipCountDTO(entry.getKey(), entry.getValue()))
                        .toList(),
                batch.getFailedCount(),
                requestedBy == null ? null : people.get(requestedBy),
                confirmedBy == null ? null : people.get(confirmedBy),
                batch.getCreatedAt(),
                batch.getStartedAt(),
                batch.getFinishedAt(),
                EntityTagPrecondition.format(Long.toString(batch.getVersion())),
                reviews.findByWorkspaceIdAndBatchIdOrderByCreatedAtAsc(batch.getWorkspaceId(), batch.getId()).stream()
                        .map(r -> r.getId())
                        .toList(),
                targetIds(batch));
    }

    private List<String> targetIds(ReviewBatch batch) {
        return targets.findByWorkspaceIdAndBatchIdOrderByItemIdAsc(batch.getWorkspaceId(), batch.getId()).stream()
                .map(t -> Long.toString(t.getItemId()))
                .toList();
    }

    static void checkVersion(long version, @Nullable EntityTagPrecondition precondition) {
        if (precondition == null)
            throw new ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED, "Send If-Match for this update.");
        if (!precondition.matches(Long.toString(version)))
            throw new ResponseStatusException(
                    HttpStatus.PRECONDITION_FAILED, "The record changed. Reload it before this update.");
    }

    static @Nullable String decimal(@Nullable BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }
}

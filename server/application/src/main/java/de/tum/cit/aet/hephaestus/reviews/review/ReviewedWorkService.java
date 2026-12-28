package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFeedback;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository.Finding;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository.WorkGroup;
import de.tum.cit.aet.hephaestus.reviews.review.dto.MemberReviewActivityDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.MemberReviewActivityDTO.AttemptDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewedWorkDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewedWorkDTO.DeliveryDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewedWorkDTO.FindingDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@ConditionalOnServerRole
@Service
@RequiredArgsConstructor
class ReviewedWorkService {
    private final ReviewItemRepository items;
    private final ReviewMemberRepository members;
    private final CurrentDeveloperLookup developer;
    private final WorkspaceAccessService access;
    private final ReviewLiveQueryService live;
    private final ProductReferenceQuery references;
    private final Practices practices;
    private final ResultFeedback feedback;
    private final EvidenceAuthorization authorization;
    private final ResultRepository resultRepository;

    private final WorkspaceMemberships memberships;
    private final AccountReferenceService accounts;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<MemberReviewActivityDTO> coverage(long workspaceId, Instant from, Instant to) {
        if (from.isAfter(to)) throw new IllegalArgumentException("The start date must not be after the end date.");
        var people = accounts.references(workspaceId, memberships.currentAccountIds(workspaceId));
        var subjects = items.reviewSubjects(workspaceId, from, to);
        var byPerson =
                subjects.stream().collect(Collectors.groupingBy(ReviewItemRepository.ReviewSubject::getAccountId));
        var labels = references.items(
                workspaceId,
                subjects.stream()
                        .map(ReviewItemRepository.ReviewSubject::getItemId)
                        .distinct()
                        .toList());
        return people.entrySet().stream()
                .filter(entry -> entry.getValue().status() == Account.Status.ACTIVE)
                .sorted(Entry.comparingByKey())
                .map(entry -> new MemberReviewActivityDTO(
                        entry.getValue(),
                        byPerson.getOrDefault(entry.getKey(), List.of()).stream()
                                .map(row -> new AttemptDTO(
                                        row.getReviewId(),
                                        row.getCreatedAt(),
                                        ReviewStatus.valueOf(row.getStatus()),
                                        labels.get(row.getItemId())))
                                .distinct()
                                .toList()))
                .toList();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CursorPageDTO<ReviewedWorkDTO> list(
            long workspaceId, @Nullable Long personId, @Nullable Long itemId, @Nullable String cursor, int size) {
        if (size < 1 || size > 50) throw new IllegalArgumentException("Invalid work page size");
        long reader = developer.currentDeveloperIdElseThrow();
        long account = personId == null ? reader : personId;
        if (account != reader
                && (!access.isAdminWithoutElevation()
                        || members.memberAccountIds(workspaceId, List.of(account))
                                .isEmpty())) {
            throw new EntityNotFoundException("Person", account);
        }
        var before = TimeUuidCursor.decode(cursor);
        var naming = items.practicesNamingPerson(workspaceId, account);
        var enabled = account == reader ? live.enabled(workspaceId, naming) : naming;
        if (enabled.isEmpty()) return CursorPageDTO.empty();
        var ids = enabled.toArray(Long[]::new);
        var rows = items.workGroups(
                workspaceId,
                account,
                ids,
                itemId,
                before == null ? Instant.parse("9999-12-31T23:59:59Z") : before.at(),
                before == null ? new UUID(-1, -1) : before.id(),
                size + 1);
        if (rows.isEmpty()) return CursorPageDTO.empty();
        var page = rows.stream().limit(size).toList();
        var labels = references.items(
                workspaceId, page.stream().map(WorkGroup::getItemId).toList());
        var candidates = items.findings(
                workspaceId,
                account,
                ids,
                page.stream().map(WorkGroup::getReviewId).toList());
        var facts = resultRepository
                .findByWorkspaceIdAndIdIn(
                        workspaceId,
                        candidates.stream().map(Finding::getId).distinct().toList())
                .stream()
                .map(Result::facts)
                .toList();
        var permitted = authorization.permitsAll(
                workspaceId,
                facts,
                account == reader
                        ? SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY
                        : SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
        var findings = candidates.stream()
                .filter(finding -> permitted.contains(finding.getId()))
                .toList();
        var versions = practices.versions(
                workspaceId,
                findings.stream()
                        .map(Finding::getVersionId)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet()));
        var notes = feedback.own(
                workspaceId, account, findings.stream().map(Finding::getId).toList());
        var byReview = findings.stream().collect(Collectors.groupingBy(Finding::getReviewId));
        var content = page.stream()
                .map(row -> {
                    var results = byReview.getOrDefault(row.getReviewId(), List.of());
                    var shown = results.stream()
                            .map(finding -> {
                                var version =
                                        finding.getVersionId() == null ? null : versions.get(finding.getVersionId());
                                return new FindingDTO(
                                        finding.getId(),
                                        version == null ? null : version.title(),
                                        ResultOutcome.valueOf(finding.getOutcome()));
                            })
                            .toList();
                    var deliveries = results.stream()
                            .flatMap(result -> notes.getOrDefault(result.getId(), List.of()).stream())
                            .filter(note -> note.deliveredAt() != null)
                            .map(note -> new DeliveryDTO(
                                    note.id(), note.destination(), Objects.requireNonNull(note.deliveredAt())))
                            .distinct()
                            .sorted(Comparator.comparing(DeliveryDTO::deliveredAt)
                                    .reversed()
                                    .thenComparing(DeliveryDTO::id))
                            .toList();
                    return new ReviewedWorkDTO(
                            Long.toString(row.getItemId()),
                            labels.get(row.getItemId()),
                            row.getReviewId(),
                            ReviewStatus.valueOf(row.getStatus()),
                            row.getCreatedAt(),
                            row.getAttempts(),
                            shown,
                            deliveries);
                })
                .toList();
        var last = page.getLast();
        return new CursorPageDTO<>(
                content,
                rows.size() > size ? new TimeUuidCursor(last.getCreatedAt(), last.getReviewId()).encode() : null);
    }
}

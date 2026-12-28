package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackQueryRepository.PrivateStage;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecisionRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.dto.FeedbackDecisionDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCheckDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCheckFactsDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCopyDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackSendDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.ReviewFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.ReviewFeedbackDetailDTO;
import de.tum.cit.aet.hephaestus.platform.counts.SmallCounts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.TeamContent;
import de.tum.cit.aet.hephaestus.reviews.review.TeamContentReader;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReasonCountDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FeedbackReadService {
    private final FeedbackRepository feedback;
    private final FeedbackBasisRead basisRead;
    private final FeedbackSendQueue sends;
    private final FeedbackVisibilityService visibility;
    private final MarkedComments markedComments;
    private final FeedbackDecisionRepository decisions;
    private final ProductReferenceQuery references;
    private final FeedbackReviews reviews;
    private final FeedbackQueryRepository queries;
    private final FeedbackListReadQuery listRead;
    /** The teams whose feedback the reader may read, as the readable fragments take them (ADR 0167 decision 3). */
    private final TeamContentReader teamContent;

    private final Clock clock;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    MentoringDeliverySummary deliverySummary(long workspaceId) {
        var to = clock.instant()
                .atOffset(ZoneOffset.UTC)
                .truncatedTo(ChronoUnit.DAYS)
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                .toInstant();
        var from = to.minus(7, ChronoUnit.DAYS);
        var content = teamContent.read(workspaceId);
        var failures =
                queries
                        .openDeliveryFailures(workspaceId, content.teamsParameter(), content.endedReviewsParameter())
                        .stream()
                        .map(row -> new MentoringDeliveryFailure(
                                row.getReason(),
                                deliveryProblem(row.getReason()),
                                row.getCount(),
                                row.getOldestFailure()))
                        .toList();
        var previousFrom = from.minus(7, ChronoUnit.DAYS);
        var posted = queries
                .postedCommentsByDay(
                        workspaceId, content.teamsParameter(), content.endedReviewsParameter(), previousFrom, to)
                .stream()
                .map(row -> new MentoringPostedDay(row.getDay(), row.getCount()))
                .toList();
        var outcomes = queries
                .publicDeliveryOutcomes(
                        workspaceId, content.teamsParameter(), content.endedReviewsParameter(), previousFrom, from, to)
                .stream()
                .map(row -> new MentoringDeliveryOutcome(row.getState(), row.getCurrentCount(), row.getPreviousCount()))
                .toList();
        return new MentoringDeliverySummary(
                privateFeedbackPeriod(workspaceId, from, to),
                new MentoringFeedbackPeriod(previousFrom, from, List.of(), List.of()),
                failures,
                posted,
                outcomes);
    }

    private MentoringFeedbackPeriod privateFeedbackPeriod(long workspaceId, Instant from, Instant to) {
        var stages = queries.privateFeedbackStages(workspaceId, from, to).stream()
                .collect(Collectors.toMap(FeedbackQueryRepository.PrivateStage::getStage, Function.identity()));
        var counts = Arrays.stream(MentoringFeedbackPeriod.Stage.values())
                .map(stage ->
                        new MentoringFeedbackPeriod.StageCount(stage, shownPrivateStage(stages.get(stage.name()))))
                .toList();
        var reasons = queries.privateFeedbackReasons(workspaceId, from, to);
        // Keep the entire private split out if any reason could point to a small group of recipients.
        var breakdown = shownPrivateStage(stages.get(MentoringFeedbackPeriod.Stage.WITHHELD.name())) == null
                        || reasons.size() < 2
                        || reasons.stream()
                                .anyMatch(row -> !SmallCounts.enough(row.getRecipients())
                                        || !SmallCounts.enough(row.getOthers()))
                ? List.<ReasonCountDTO>of()
                : reasons.stream()
                        .map(row -> new ReasonCountDTO(row.getReason(), description(row.getReason()), row.getCount()))
                        .toList();
        return new MentoringFeedbackPeriod(from, to, counts, breakdown);
    }

    private static @Nullable Long shownPrivateStage(@Nullable PrivateStage stage) {
        if (stage == null) return 0L;
        return SmallCounts.enough(stage.getRecipients())
                        && (MentoringFeedbackPeriod.Stage.PREPARED.name().equals(stage.getStage())
                                || SmallCounts.enough(stage.getOthers()))
                ? stage.getPieces()
                : null;
    }

    private static String deliveryProblem(String reason) {
        var parts = reason.split("/", 2);
        String place = switch (parts[0]) {
            case "GITHUB" -> " on GitHub";
            case "GITLAB" -> " on GitLab";
            default -> "";
        };
        return switch (parts[1]) {
            case "UNCONFIRMED" -> "Delivery is unconfirmed" + place;
            case "REMOVAL_FAILED" -> "Comment removal failed" + place;
            default -> "Comment delivery failed" + place;
        };
    }

    Page<MentoringComment> comments(
            long workspaceId,
            boolean failed,
            @Nullable String reason,
            @Nullable LocalDate firstPostedDay,
            @Nullable LocalDate lastPostedDay,
            Pageable pageable) {
        var content = teamContent.read(workspaceId);
        var teams = content.teamsParameter();
        var ended = content.endedReviewsParameter();
        var postedFrom =
                firstPostedDay == null ? null : firstPostedDay.atStartOfDay().toInstant(ZoneOffset.UTC);
        var postedTo = lastPostedDay == null
                ? null
                : lastPostedDay.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        var page = PageableExecutionUtils.getPage(
                queries.workComments(workspaceId, teams, ended, failed, reason, postedFrom, postedTo, pageable),
                pageable,
                () -> queries.countWorkComments(workspaceId, teams, ended, failed, reason, postedFrom, postedTo));
        var items = references.items(
                workspaceId,
                page.getContent().stream()
                        .map(FeedbackQueryRepository.WorkComment::getItemId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList());
        return page.map(row -> new MentoringComment(
                row.getCopyId(),
                row.getFeedbackId(),
                row.getReviewId(),
                row.getItemId() == null ? null : items.get(row.getItemId()),
                MentoringComment.State.valueOf(row.getState()),
                row.getPostedAt(),
                row.getAttemptedAt()));
    }

    public Page<ReviewFeedbackDTO> list(long workspaceId, FeedbackQueryFilter filter, Pageable pageable) {
        return listRead.list(workspaceId, filter, pageable, teamContent.read(workspaceId));
    }

    public long count(long workspaceId, FeedbackQueryFilter filter) {
        return listRead.count(workspaceId, filter, teamContent.read(workspaceId));
    }

    public long countSent(long workspaceId, Instant since, Instant until) {
        var content = teamContent.read(workspaceId);
        return queries.countSent(workspaceId, since, until, content.teamsParameter(), content.endedReviewsParameter());
    }

    public boolean hasUnresolvedCommentDelivery(long workspaceId) {
        return count(
                        workspaceId,
                        new FeedbackQueryFilter(
                                null,
                                null,
                                null,
                                null,
                                null,
                                List.of(FeedbackDestination.ON_WORK),
                                List.of(FeedbackState.FAILED, FeedbackState.UNCONFIRMED),
                                null,
                                null,
                                false,
                                null,
                                null,
                                null,
                                null))
                > 0;
    }

    public List<ReasonCountDTO> locations(long workspaceId, FeedbackQueryFilter filter) {
        return counts(workspaceId, filter, true);
    }

    public List<ReasonCountDTO> reasons(long workspaceId, FeedbackQueryFilter filter) {
        return counts(workspaceId, filter, false);
    }

    private List<ReasonCountDTO> counts(long workspaceId, FeedbackQueryFilter filter, boolean byLocation) {
        return listRead.counts(workspaceId, filter, byLocation, teamContent.read(workspaceId)).stream()
                .map(row -> new ReasonCountDTO(row.getReason(), description(row.getReason()), row.getCount()))
                .toList();
    }

    private static String description(String value) {
        String words = value.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    ReviewFeedbackDetailDTO detailOnWork(long workspaceId, UUID id) {
        return detail(workspaceId, id, true);
    }

    List<FeedbackDecisionDTO> decisionHistoryOnWork(long workspaceId, UUID id) {
        requireOnWork(readable(workspaceId, id, teamContent.read(workspaceId)));
        return history(workspaceId, id);
    }

    void requireOnWorkForWrite(long workspaceId, UUID id) {
        requireOnWork(readable(workspaceId, id, TeamContent.NONE));
    }

    private static void requireOnWork(Feedback row) {
        if (row.getDestination() != FeedbackDestination.ON_WORK) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Feedback was not found.");
        }
    }

    public ReviewFeedbackDetailDTO detail(long workspaceId, UUID id) {
        return detail(workspaceId, id, false);
    }

    private ReviewFeedbackDetailDTO detail(long workspaceId, UUID id, boolean onWorkOnly) {
        var content = teamContent.read(workspaceId);
        var row = readable(workspaceId, id, content);
        if (onWorkOnly) requireOnWork(row);
        var summary = listRead.summary(
                row,
                queries.locations(workspaceId, List.of(id), content.teamsParameter(), content.endedReviewsParameter())
                        .getFirst()
                        .getLocation(),
                content);
        var selected = basisRead.read(workspaceId, id, content);
        var bound = basisRead.bound(workspaceId, selected);
        boolean readable = row.getDestination() == FeedbackDestination.ON_WORK && selected.readable();
        var comments = markedComments.read(row);
        var stored = comments.copies();
        var actualCopies = stored.stream()
                .filter(copy ->
                        !StaffStopReasons.hidesCopy(row.getDestination(), row.getStopReason(), copy.getStopReason()))
                .map(copy -> staffCopy(copy, readable, summary.withdrawn(), comments.marked()))
                .toList();
        // A send that a removal queued would say that the developer answered, and when. Without a withdrawal, staff
        // read no retraction at all: one that they read only for a mark would tell of a removal where it is missing.
        // While a withdrawal stands, staff follow how it goes. The open send of a removal serves the withdrawal too,
        // so staff read it from then on.
        var removalAsked = stored.stream()
                .map(FeedbackCopy::getRemovalAskedAt)
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder());
        var withdrawnAt = Optional.ofNullable(
                visibility.withdrawnAt(workspaceId, List.of(id)).get(id));
        // A send that ended for a reason that staff do not read would say so in its attempts and its error.
        var activeSend = StaffStopReasons.folded(row.getStopReason())
                ? List.<FeedbackSendDTO>of()
                : (withdrawnAt.isPresent()
                                ? sends.current(workspaceId, id)
                                : sends.currentWithoutRetraction(workspaceId, id, removalAsked.orElse(null)))
                                .map(send -> FeedbackSendDTO.from(send, sends.awaitingWriteProof(send)))
                                .map(send -> removalAsked
                                        .filter(asked -> !send.createdAt().isBefore(asked))
                                        .flatMap(_ -> withdrawnAt)
                                        .map(send::notBefore)
                                        .orElse(send))
                                .stream()
                                .toList();
        return new ReviewFeedbackDetailDTO(
                summary.id(),
                summary.reviewId(),
                summary.item(),
                summary.person(),
                summary.destination(),
                summary.state(),
                summary.stopReason(),
                summary.location(),
                summary.replacesId(),
                summary.createdAt(),
                summary.deliveredAt(),
                summary.bodyPreview(),
                summary.bodyTruncated(),
                summary.textHidden(),
                summary.unverifiedHistory(),
                summary.resultCount(),
                summary.copyCounts(),
                summary.withdrawn(),
                summary.withdrawn() ? null : comments.state(),
                readable && !StaffStopReasons.folded(row.getStopReason()) ? row.getBody() : null,
                bound,
                actualCopies,
                activeSend,
                history(workspaceId, id),
                checks(row));
    }

    public List<FeedbackDecisionDTO> decisionHistory(long workspaceId, UUID id) {
        readable(workspaceId, id, teamContent.read(workspaceId));
        return history(workspaceId, id);
    }

    /** The decisions on feedback that the caller already found readable. */
    private List<FeedbackDecisionDTO> history(long workspaceId, UUID id) {
        var rows = decisions.findByWorkspaceIdAndFeedbackIdOrderByDecidedAtDescIdDesc(workspaceId, id);
        var actors = references.accounts(
                workspaceId,
                rows.stream()
                        .map(row -> row.getActorAccountId())
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList());
        return rows.stream()
                .map(row -> FeedbackDecisionDTO.from(row, actors.get(row.getActorAccountId())))
                .toList();
    }

    public List<FeedbackCheckDTO> reviewChecks(long workspaceId, UUID reviewId, long readerAccountId) {
        var content = teamContent.read(workspaceId);
        var readable = reviews.requireReadable(workspaceId, reviewId, readerAccountId, content);
        var rows = feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(workspaceId, readable);
        // Private feedback of this review is not shown. A team's feedback is shown only to the team, and only until the
        // submitted version of its review, or of the review of a source, ends.
        var shown = rows.isEmpty()
                ? Set.<UUID>of()
                : Set.copyOf(feedback.findReadableIds(
                        workspaceId,
                        rows.stream().map(Feedback::getId).toList(),
                        content.teamsParameter(),
                        content.endedReviewsParameter()));
        return rows.stream()
                .filter(row -> shown.contains(row.getId()))
                .flatMap(row -> checks(row).stream())
                .toList();
    }

    /**
     * The checks as staff read them. Only some of the reasons that staff read as one come from a check, so a check that
     * failed for one of them, or the checks of feedback that such a reason stopped, would tell those reasons apart.
     */
    private static List<FeedbackCheckDTO> checks(Feedback row) {
        if (StaffStopReasons.folded(row.getStopReason())) return List.of();
        return row.getChecks().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .flatMap(entry -> entry.getValue().checks().stream())
                .filter(check -> !StaffStopReasons.folded(check.reason()))
                .map(check -> new FeedbackCheckDTO(
                        check.stage(),
                        check.allowed(),
                        check.reason(),
                        check.checkedAt(),
                        FeedbackCheckFactsDTO.from(check.facts())))
                .toList();
    }

    /** Staff writes exclude team reviews as well as private conversations. */
    public void requireShown(long workspaceId, UUID id) {
        readable(workspaceId, id, TeamContent.NONE);
    }

    /**
     * Feedback that the reader may read; another team's feedback reads as unknown.
     * Feedback that rests on an ended submitted version reads as gone (410).
     */
    private Feedback readable(long workspaceId, UUID id, TeamContent content) {
        return content.require(
                ended -> feedback.findReadable(id, workspaceId, content.teamsParameter(), ended), "Feedback", id);
    }

    /** One copy as staff read it, without its text and place unless the work shows them. */
    private static FeedbackCopyDTO staffCopy(FeedbackCopy copy, boolean readable, boolean withdrawn, Set<UUID> marked) {
        // How the removal that a developer asked for went says that the developer asked. A marked copy hides the same,
        // because a marked copy that hid it only after a request would say so too.
        boolean removing = !withdrawn
                && (marked.contains(copy.getId()) || copy.getRemovalAskedAt() != null)
                && (copy.getState() == FeedbackCopyState.POSTED || copy.getState() == FeedbackCopyState.RETRACTED);
        boolean hidden = removing || StaffStopReasons.folded(copy.getStopReason());
        return new FeedbackCopyDTO(
                copy.getId(),
                copy.getKind(),
                copy.getPosition(),
                readable ? copy.getBody() : null,
                readable ? copy.getPath() : null,
                readable ? copy.getStartLine() : null,
                readable ? copy.getEndLine() : null,
                readable ? copy.getSide() : null,
                copy.shownState(),
                copy.getWriteStartedAt(),
                copy.getExternalUrl(),
                copy.getExternalRef(),
                copy.getPostedAt(),
                removing ? null : StaffStopReasons.shown(copy.getStopReason()),
                hidden ? null : copy.getLastError(),
                hidden ? null : copy.getReadback());
    }
}

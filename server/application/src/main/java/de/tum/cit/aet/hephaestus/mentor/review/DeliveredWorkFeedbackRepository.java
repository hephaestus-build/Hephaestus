package de.tum.cit.aet.hephaestus.mentor.review;

import de.tum.cit.aet.hephaestus.delivery.review.dto.DeliveredFeedbackPracticeDTO;
import de.tum.cit.aet.hephaestus.delivery.review.dto.DeliveredWorkFeedbackCopyDTO;
import de.tum.cit.aet.hephaestus.delivery.review.dto.DeliveredWorkFeedbackItemDTO;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.reviews.review.TeamAudience;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

@ConditionalOnServerRole
interface DeliveredWorkFeedbackRepository extends Repository<Feedback, UUID> {
    /**
     * The pieces with their confirmed copies, in the order of {@code pieces}.
     *
     * @param practices the versions to name for each piece, in the order to show them; a piece without an entry names
     *     none
     */
    default List<DeliveredWorkFeedbackItemDTO> describe(
            long ws, List<DeliveredRow> pieces, Map<UUID, List<VersionFacts>> practices) {
        if (pieces.isEmpty()) return List.of();
        var copies = copies(ws, pieces.stream().map(DeliveredRow::getId).toList()).stream()
                .collect(Collectors.groupingBy(CopyRow::getFeedbackId));
        return pieces.stream()
                .map(piece -> new DeliveredWorkFeedbackItemDTO(
                        piece.getId(),
                        piece.getDeliveredAt(),
                        practices.getOrDefault(piece.getId(), List.of()).stream()
                                .map(version -> new DeliveredFeedbackPracticeDTO(
                                        version.practiceSlug(),
                                        // Only a version from before each version needed a name has none.
                                        Objects.requireNonNullElse(version.title(), version.practiceSlug())))
                                .distinct()
                                .toList(),
                        copies.getOrDefault(piece.getId(), List.of()).stream()
                                .map(copy -> {
                                    var side = copy.getSide();
                                    return new DeliveredWorkFeedbackCopyDTO(
                                            copy.getId(),
                                            FeedbackCopyKind.valueOf(copy.getKind()),
                                            copy.getExternalRef(),
                                            copy.getExternalUrl(),
                                            copy.getPath(),
                                            copy.getStartLine(),
                                            copy.getEndLine(),
                                            side == null ? null : CitationSide.valueOf(side),
                                            copy.getPostedAt());
                                })
                                .toList()))
                .toList();
    }

    @Query(value = """
        SELECT f.id,COALESCE(f.delivered_at,min(c.posted_at)) AS deliveredAt
        FROM feedback f JOIN feedback_copy c ON c.feedback_id=f.id AND c.workspace_id=f.workspace_id
        WHERE f.workspace_id=:ws AND f.person_account_id=:developer AND f.item_id=:item AND f.destination='ON_WORK'
          AND f.state<>'REPLACED' AND c.state='POSTED' AND c.posted_at IS NOT NULL AND\s""" + TeamAudience.FEEDBACK + """
        GROUP BY f.id,f.delivered_at ORDER BY COALESCE(f.delivered_at,min(c.posted_at)) DESC,f.id::text DESC LIMIT 50
        """, nativeQuery = true)
    List<DeliveredRow> delivered(long ws, long developer, long item);

    /** Each result behind the pieces once, with the version of the practice that it was checked with. */
    @Query(value = """
        SELECT DISTINCT b.feedback_id AS feedbackId,b.result_id AS resultId,r.practice_version_id AS versionId
        FROM feedback_basis b JOIN result r ON r.id=b.result_id AND r.workspace_id=b.workspace_id
        WHERE b.workspace_id=:ws AND b.feedback_id IN (:feedback)
        """, nativeQuery = true)
    List<BasisRow> basis(long ws, Collection<UUID> feedback);

    @Query(value = """
        SELECT feedback_id AS feedbackId,id,kind,external_ref AS externalRef,external_url AS externalUrl,path,
          start_line AS startLine,end_line AS endLine,side,posted_at AS postedAt FROM feedback_copy
        WHERE workspace_id=:ws AND feedback_id IN (:feedback) AND state='POSTED' AND posted_at IS NOT NULL
        ORDER BY position,id::text
        """, nativeQuery = true)
    List<CopyRow> copies(long ws, Collection<UUID> feedback);

    interface DeliveredRow {
        UUID getId();

        Instant getDeliveredAt();
    }

    interface BasisRow {
        UUID getFeedbackId();

        UUID getResultId();

        @Nullable
        Long getVersionId();
    }

    interface CopyRow {
        UUID getFeedbackId();

        UUID getId();

        String getKind();

        @Nullable
        String getExternalRef();

        @Nullable
        String getExternalUrl();

        @Nullable
        String getPath();

        @Nullable
        Integer getStartLine();

        @Nullable
        Integer getEndLine();

        @Nullable
        String getSide();

        Instant getPostedAt();
    }
}

package de.tum.cit.aet.hephaestus.mentoring.review;

import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentoring.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackAudience;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.DeliveredFeedbackPracticeDTO;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.DeliveredWorkFeedbackCopyDTO;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.DeliveredWorkFeedbackItemDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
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
import org.springframework.transaction.annotation.Transactional;

@ConditionalOnServerRole
@Transactional(readOnly = true)
interface DeliveredWorkFeedbackRepository extends Repository<Feedback, UUID> {
    /**
     * The pieces with their copies, in the order of {@code pieces}. It runs no statement.
     *
     * @param practices the versions to name for each piece, in the order to show them; a piece without an entry names
     *     none
     */
    static List<DeliveredWorkFeedbackItemDTO> describe(
            List<DeliveredRow> pieces, List<CopyRow> copies, Map<UUID, List<VersionFacts>> practices) {
        var copiesByPiece = copies.stream().collect(Collectors.groupingBy(CopyRow::getFeedbackId));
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
                        copiesByPiece.getOrDefault(piece.getId(), List.of()).stream()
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
        SELECT f.id,COALESCE(f.delivered_at,min(cp.posted_at)) AS deliveredAt
        FROM feedback f JOIN feedback_copy c ON c.feedback_id=f.id AND c.workspace_id=f.workspace_id JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
        WHERE f.workspace_id=:ws AND f.person_account_id=:developer AND f.item_id=:item AND f.destination='ON_WORK'
          AND f.state<>'REPLACED' AND cp.state='POSTED' AND cp.seen<>'GONE' AND cp.posted_at IS NOT NULL AND\s""" + FeedbackAudience.SHOWN + """
        GROUP BY f.id,f.delivered_at ORDER BY COALESCE(f.delivered_at,min(cp.posted_at)) DESC,f.id::text DESC LIMIT 50
        """, nativeQuery = true)
    List<DeliveredRow> delivered(long ws, long developer, long item);

    /** Each check behind the pieces once, with the version of the practice that it was checked with. */
    @Query(value = """
        SELECT DISTINCT b.feedback_id AS feedbackId,b.check_id AS checkId,r.practice_version_id AS versionId
        FROM text_source b JOIN review_check r ON r.id=b.check_id AND r.workspace_id=b.workspace_id
        WHERE b.workspace_id=:ws AND b.feedback_id IN (:feedback)
        """, nativeQuery = true)
    List<BasisRow> basis(long ws, Collection<UUID> feedback);

    @Query(value = """
        SELECT feedback_id AS feedbackId,id,kind,external_ref AS externalRef,external_url AS externalUrl,path,
          start_line AS startLine,end_line AS endLine,side,posted_at AS postedAt FROM feedback_copy c
        JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
        WHERE c.workspace_id=:ws AND feedback_id IN (:feedback) AND state='POSTED' AND cp.seen<>'GONE' AND posted_at IS NOT NULL
        ORDER BY position,id::text
        """, nativeQuery = true)
    List<CopyRow> copies(long ws, Collection<UUID> feedback);

    interface DeliveredRow {
        UUID getId();

        Instant getDeliveredAt();
    }

    interface BasisRow {
        UUID getFeedbackId();

        UUID getCheckId();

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

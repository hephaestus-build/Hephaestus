package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackFlagDTO;
import de.tum.cit.aet.hephaestus.practices.review.TeamAudience;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FlagCorrections {
    private final FeedbackFlagRepository flags;

    static final String VISIBLE_BASIS = """
        FROM feedback_basis b
        JOIN feedback_flag fg ON fg.workspace_id=b.workspace_id AND fg.feedback_id=b.feedback_id
        JOIN feedback_flag_reader fr ON fr.workspace_id=fg.workspace_id AND fr.flag_id=fg.id
        JOIN feedback f ON f.workspace_id=fg.workspace_id AND f.id=fg.feedback_id
        WHERE fg.withdrawn_at IS NULL AND fr.account_id=:readerAccountId
          AND public.is_active_workspace_administrator(fr.workspace_id,fr.account_id) AND
        """ + TeamAudience.FEEDBACK;

    /** Native SQL on result alias {@code r}. Bind {@code :readerAccountId} to the caller. */
    public static final String RESULT_IN_CORRECTION =
            "EXISTS (SELECT 1 " + VISIBLE_BASIS + " AND b.workspace_id=r.workspace_id AND b.result_id=r.id)";

    /** Native SQL on problem alias {@code child}, with the same bindings as {@link #RESULT_IN_CORRECTION}. */
    public static final String PROBLEM_IN_CORRECTION = "EXISTS (SELECT 1 " + VISIBLE_BASIS
            + " AND b.workspace_id=child.workspace_id AND b.result_id=child.result_id"
            + " AND (b.problem_id=child.id OR b.problem_id IS NULL))";

    /** A null problem covers the result and all its problems. */
    public record CorrectionScope(UUID resultId, @Nullable UUID problemId) {}

    /** Exact basis of the same access rule used by both list predicates. */
    public Set<CorrectionScope> inCorrection(long workspaceId, long readerAccountId, Collection<UUID> resultIds) {
        if (resultIds.isEmpty()) return Set.of();
        return Set.copyOf(flags.findCorrectionScopes(workspaceId, readerAccountId, resultIds));
    }

    /** Latest active flag for each basis in a staff page. This query reads no note. */
    public Map<CorrectionScope, Instant> latest(long workspaceId, long readerAccountId, Collection<UUID> resultIds) {
        if (resultIds.isEmpty()) return Map.of();
        return flags.findLatestReaderFlagTimes(workspaceId, readerAccountId, resultIds).stream()
                .collect(Collectors.toMap(
                        row -> new CorrectionScope(row.resultId(), row.problemId()),
                        FeedbackFlagRepository.FlagTime::flaggedAt));
    }

    public List<FeedbackFlagDTO> flags(long workspaceId, long readerAccountId, UUID resultId) {
        return flags.findFlags(workspaceId, readerAccountId, resultId).stream()
                .map(row -> new FeedbackFlagDTO(
                        row.feedbackId(), FeedbackDestination.valueOf(row.destination()), row.note(), row.flaggedAt()))
                .toList();
    }
}

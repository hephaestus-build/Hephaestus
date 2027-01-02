package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;
import static java.util.stream.Collectors.toSet;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.BoardFindingsRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.BoardFindings;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.BoardReviewExportRepository.Asked;
import de.tum.cit.aet.hephaestus.reviews.requests.BoardReviewAvailability;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The export holds no Check of a version that ended, also before the job that deletes such results ran. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class BoardReviewExportAdapter {
    private final BoardReviewExportRepository asked;
    private final ReviewRepository reviews;
    private final BoardReviewAvailability availability;
    private final BoardFindingsRepository said;
    private final Workspaces workspaces;
    private final OwnerScope owners;

    public List<Check> checks(long accountId) {
        Map<Long, Set<UUID>> ids = asked.findAsked(accountId).stream()
                .collect(groupingBy(Asked::workspaceId, mapping(Asked::reviewId, toSet())));
        var named = workspaces.findAll(ids.keySet());
        var checks = new ArrayList<Check>();
        // The answers and Findings open only for their workspace.
        ids.forEach((workspace, ofWorkspace) -> owners.inWorkspaceJob(
                workspace,
                // A Review goes with its workspace, so every one that was read has its workspace.
                () -> checks.addAll(checks(
                        workspace, Objects.requireNonNull(named.get(workspace)).slug(), ofWorkspace))));
        checks.sort(Comparator.comparing(Check::recordedAt));
        return List.copyOf(checks);
    }

    private List<Check> checks(long workspaceId, String workspace, Set<UUID> reviewIds) {
        var found = reviews.findByWorkspaceIdAndIdIn(workspaceId, reviewIds);
        var checks = new HashMap<UUID, List<Check>>();
        for (var review : found) checks.put(review.getId(), checks(workspaceId, workspace, review));
        // Asked after the rows: a version that ended during this read shows nothing.
        checks.keySet().removeAll(availability.unavailable(workspaceId, found));
        return checks.values().stream().flatMap(List::stream).toList();
    }

    private List<Check> checks(long workspaceId, String workspace, Review review) {
        var findings = said.ofReview(workspaceId, review.getItemId(), review.getId());
        var explained = said.explained(
                workspaceId,
                findings.stream().map(BoardFindings.Found::versionId).toList());
        Map<UUID, List<String>> statements = findings.stream()
                .flatMap(finding -> explained.getOrDefault(finding.versionId(), List.of()).stream()
                        .map(check -> Map.entry(check, finding.statement())))
                .collect(groupingBy(Map.Entry::getKey, mapping(Map.Entry::getValue, toList())));
        return said.answers(workspaceId, review.getId()).stream()
                .map(answer -> new Check(
                        workspace,
                        review.getId(),
                        review.getItemVersion(),
                        answer.question(),
                        answer.status(),
                        answer.label(),
                        answer.value(),
                        answer.total(),
                        answer.unit(),
                        answer.explanation(),
                        statements.getOrDefault(answer.checkId(), List.of()),
                        answer.recordedAt()))
                .toList();
    }

    /**
     * One Check, oldest first. It is about the captured work, and names no person.
     *
     * @param versionId the captured version that the Review read, as the export's captured work names it
     * @param status whether the question was answered, or why not
     * @param answer the answer in words, if it is not a number
     * @param findings what each Finding that explains the answer says
     */
    public record Check(
            String workspace,
            UUID reviewId,
            @Nullable String versionId,
            String question,
            String status,
            @Nullable String answer,
            @Nullable BigDecimal value,
            @Nullable BigDecimal total,
            @Nullable String unit,
            @Nullable String explanation,
            List<String> findings,
            Instant recordedAt) {
        public Check {
            findings = List.copyOf(findings);
        }
    }
}

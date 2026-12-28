package de.tum.cit.aet.hephaestus.reviews.scan;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.reviews.result.ResultProofMapper;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.review.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanEvidencePolicy;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanMembershipQueries;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportCursor;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanPracticeReportDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.Comparison;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemBaselineState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanExport;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanExportLocation;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanExportProblem;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanReportExporter;
import de.tum.cit.aet.hephaestus.work.spi.ItemExclusionReason;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
// An export reads every problem of the scan, so it gets longer than one page read (PageReadSnapshot).
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 300)
public class ScanExportService {
    private final ScanReportQueryService query;
    private final ScanReportItemsService items;
    private final ScanReportService reports;
    private final ScanEvidencePolicy eligibility;
    private final ProblemComparison comparison;
    private final ReviewPracticeQueries practices;
    private final ResultProofMapper proof;
    private final ReviewItemRepository members;
    private final ReviewPracticeRepository assignments;
    private final ResultRepository results;
    private final ScanReportExporter exporter;
    private final JsonMapper json;

    public byte[] sarif(long workspaceId, UUID id) {
        var review = reports.requireShown(workspaceId, id);
        reports.requireRaw(review);
        if (!review.getStatus().isTerminal())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Wait for the review to finish before exporting.");
        var frozen = reports.recorded(review);
        // SARIF locates each problem in a file. A practice of the repository itself has no file, so its problems stay
        // in the report, and the export counts them instead of listing them (ADR 0167 decision 5).
        Set<Long> itemLevel = assignments.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, id).stream()
                .filter(practice -> practice.getLevel() == PracticeLevel.ITEM)
                .map(ReviewPractice::getPracticeId)
                .collect(Collectors.toSet());
        var filePractices = frozen.practices().stream()
                .filter(practice -> !itemLevel.contains(Long.parseLong(practice.practiceId())))
                .toList();
        long itemLevelProblems = 0;
        var repositoryUrl = query.repositoryUrl(review);
        if (repositoryUrl == null)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The repository source is unavailable for export.");
        // Judged at export time, not when the scan ran, from the visibility Hephaestus last recorded and its
        // confirmation window (ADR 0125 decision 7).
        switch (query.repositoryVisibility(review)) {
            case PUBLIC -> {}
            case NOT_PUBLIC ->
                throw new ResponseStatusException(HttpStatus.CONFLICT, "The export covers public repositories only.");
            // The daily sync confirms a public repository again; a stopped or failing sync never does.
            case UNCONFIRMED ->
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Hephaestus has not confirmed recently that this repository is public. The export covers public"
                                + " repositories only.");
        }
        var versionIds = filePractices.stream()
                .map(p -> Long.parseLong(p.practiceVersionId()))
                .collect(Collectors.toSet());
        var exportVersions = new HashMap<>(practices.versions(workspaceId, versionIds));
        var exported = new ArrayList<ScanExportProblem>();
        ScanReportCursor after = null;
        while (true) {
            var rows = items.problemRows(
                    review, new ScanMembershipQueries.ProblemFilter(null, null, null, null, false), after, 256);
            if (rows.isEmpty()) break;
            after = rows.getLast().key();
            boolean last = rows.size() < 256;
            var page = rows.stream()
                    .filter(row -> !itemLevel.contains(row.key().practiceId()))
                    .toList();
            // Counted as a file's problem would be exported: an incorrect or accepted mark leaves it out.
            var repository = rows.stream()
                    .filter(row -> itemLevel.contains(row.key().practiceId()))
                    .map(ScanReportItemsService.ProblemRow::result)
                    .toList();
            var unmarkedRepository = eligibility.unmarked(review, repository);
            itemLevelProblems += repository.stream()
                    .filter(result -> unmarkedRepository.contains(result.getId()))
                    .count();
            if (page.isEmpty()) {
                if (last) break;
                continue;
            }
            var unmarked = eligibility.unmarked(
                    review,
                    page.stream().map(ScanReportItemsService.ProblemRow::result).toList());
            var pageProof = proof.snapshots(
                    workspaceId,
                    page.stream()
                            .map(ScanReportItemsService.ProblemRow::result)
                            .filter(result -> unmarked.contains(result.getId()))
                            .toList());
            var missingVersions = page.stream()
                    .map(p -> p.result().getPracticeVersionId())
                    .filter(Objects::nonNull)
                    .filter(v -> !exportVersions.containsKey(v))
                    .collect(Collectors.toSet());
            if (!missingVersions.isEmpty()) exportVersions.putAll(practices.versions(workspaceId, missingVersions));
            var memberRows = members.findByWorkspaceIdAndReviewIdAndItemIdIn(
                    workspaceId,
                    id,
                    page.stream().map(p -> p.key().itemId()).distinct().toList());
            var currentRows = results.findByWorkspaceIdAndIdIn(
                    workspaceId,
                    memberRows.stream()
                            .map(ReviewItem::getResultId)
                            .filter(Objects::nonNull)
                            .distinct()
                            .toList());
            var currentAllowed = eligibility.permitted(review, currentRows);
            var currentUnmarked = eligibility.unmarked(review, currentRows);
            var currentByKey = memberRows.stream()
                    .filter(m -> m.getResultId() != null)
                    .collect(Collectors.toMap(m -> new Key(m.getPracticeId(), m.getItemId()), ReviewItem::getResultId));
            for (var row : page) {
                if (!unmarked.contains(row.result().getId())) continue;
                if (row.dto().baselineState() == ProblemBaselineState.ABSENT) {
                    var currentId = currentByKey.get(
                            new Key(row.key().practiceId(), row.key().itemId()));
                    if (currentId == null
                            || !currentAllowed.contains(currentId)
                            || !currentUnmarked.contains(currentId)) continue;
                }
                var result = row.result();
                var candidate = Objects.requireNonNull(pageProof.get(result.getId()));
                var ownPath = Objects.requireNonNull(row.dto().item().path());
                var identity = comparison.identities(candidate, ownPath).entrySet().stream()
                        .filter(e ->
                                e.getValue().id().equals(row.dto().problem().id()))
                        .findFirst()
                        .orElseThrow()
                        .getKey();
                var version = Objects.requireNonNull(PracticeVersionFacts.pinned(
                        exportVersions, result.getPracticeId(), result.getPracticeVersionId()));
                var definition = json.convertValue(version.definition(), PracticeDefinition.class);
                var p = candidate.problems().stream()
                        .filter(child -> child.id().equals(row.dto().problem().id()))
                        .findFirst()
                        .orElseThrow()
                        .candidate();
                exported.add(new ScanExportProblem(
                        row.dto().problem().id(),
                        result.getId(),
                        result.getItemId(),
                        Objects.requireNonNull(result.getItemVersion()),
                        candidate.candidate().practiceVersionId(),
                        row.dto().practiceSlug(),
                        definition.name(),
                        definition.criteria(),
                        version.reviewDigest(),
                        p.severity().name(),
                        p.summary(),
                        ownPath,
                        identity,
                        row.dto().baselineState() == null
                                ? null
                                : row.dto().baselineState().name(),
                        row.dto().baselineState() == ProblemBaselineState.ABSENT,
                        p.citations().stream()
                                .map(c -> new ScanExportLocation(c.path(), c.startLine(), c.endLine(), c.shownQuote()))
                                .toList()));
            }
            if (last) break;
        }
        // The practices of a scan share the one review model, and a practice that names no model adds none to the
        // report.
        var method = filePractices.stream()
                .map(p -> p.method())
                .filter(used -> !used.models().isEmpty())
                .findFirst()
                .orElseGet(() -> filePractices.getFirst().method());
        var counts = reports.currentCounts(review);
        var recordedCount = frozen.recordedCounts();
        var marked = reports.markedCounts(review);
        // A gap in the proof of the repository's own pair is not a gap in the files' run (ADR 0167 decision 5): the
        // scan's availability still counts it among the pairs whose proof is withheld.
        int unavailableProof = filePractices.stream()
                        .mapToInt(p -> reports.withheldProofPairs(review, Long.parseLong(p.practiceId())))
                        .sum()
                + frozen.redactedProofPairs();
        var selectors = filePractices.stream()
                .map(p -> {
                    var pinned = json.convertValue(
                            Objects.requireNonNull(PracticeVersionFacts.pinned(
                                            exportVersions,
                                            Long.parseLong(p.practiceId()),
                                            Long.parseLong(p.practiceVersionId())))
                                    .definition(),
                            PracticeDefinition.class);
                    var selected = new TreeMap<String, Object>();
                    selected.put("practiceId", p.practiceId());
                    selected.put("reviewDigest", p.reviewDigest());
                    selected.put("scan", Objects.requireNonNull(pinned.scan()));
                    return selected;
                })
                .toList();
        var exportCounts = new TreeMap<String, Long>();
        exportCounts.put("reviewed", (long) counts.reviewed());
        exportCounts.put("reused", (long) counts.reused());
        exportCounts.put("withheld", (long) counts.withheld());
        exportCounts.put("notReviewed", (long) counts.notReviewed());
        var exclusions = reports.exclusions(review);
        if (exclusions != null) {
            exportCounts.put("excludedFiles", (long) exclusions.size());
            exportCounts.put(
                    "excludedTooLarge",
                    exclusions.stream()
                            .filter(e -> e.reason() == ItemExclusionReason.FILE_TOO_LARGE)
                            .count());
            exportCounts.put(
                    "excludedBinary",
                    exclusions.stream()
                            .filter(e -> e.reason() == ItemExclusionReason.BINARY_FILE)
                            .count());
        }
        exportCounts.put("openProblems", (long) counts.openProblems());
        exportCounts.put("recordedProblems", (long) recordedCount.problems());
        exportCounts.put("exportedProblems", (long) exported.size());
        exportCounts.put("excludedIncorrect", marked.getOrDefault("INCORRECT", 0L));
        exportCounts.put("excludedAccepted", marked.getOrDefault("ACCEPTED", 0L));
        exportCounts.put("withheldProofPairs", (long) unavailableProof);
        if (!itemLevel.isEmpty()) exportCounts.put("excludedItemLevelProblems", itemLevelProblems);
        var reasons = new ArrayList<>(filePractices.stream()
                .map(p -> p.comparison().name())
                .distinct()
                .toList());
        if (unavailableProof > 0) reasons.add("PROOF_UNAVAILABLE");
        return exporter.export(new ScanExport(
                id,
                workspaceId,
                review.getItemId(),
                repositoryUrl,
                Objects.requireNonNull(review.getItemVersion()),
                ProblemComparison.sha256(json.writeValueAsString(selectors)),
                method.modelDigest(),
                method.epoch(),
                false,
                false,
                complete(review, itemLevel.isEmpty(), filePractices) && unavailableProof == 0,
                // The run's listing and baseline are those of its file practices, as its rules and reasons are: a new
                // or incomplete practice of the repository makes the report mixed, but not the files' comparison.
                review.inventoryComplete() && filePractices.stream().allMatch(p -> p.listingComplete()),
                frozen.baselineScanId(),
                filePractices.stream().allMatch(p -> p.comparison() == Comparison.COMPARABLE),
                exportCounts,
                reasons,
                exported));
    }

    /**
     * Whether the run reviewed every file pair. A scan of files only did so exactly when it is COMPLETE. With a practice
     * of the repository, a gap of that pair is not a gap of the files (ADR 0167 decision 5): the review is then
     * PARTIAL, and the report's item-level coverage shows the gap, so the run reads the files' own listing and counts.
     * A cancelled or failed scan stays incomplete, as it is without that practice.
     */
    private static boolean complete(Review review, boolean filesOnly, List<ScanPracticeReportDTO> filePractices) {
        var status = review.getStatus();
        if (filesOnly) return status == ReviewStatus.COMPLETE;
        return (status == ReviewStatus.COMPLETE || status == ReviewStatus.PARTIAL)
                && review.inventoryComplete()
                && filePractices.stream()
                        .allMatch(p -> p.listingComplete()
                                && p.counts().withheld() == 0
                                && p.counts().notReviewed() == 0);
    }

    private record Key(long practiceId, long itemId) {}
}

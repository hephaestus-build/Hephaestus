package de.tum.cit.aet.hephaestus.mentor.review;

import de.tum.cit.aet.hephaestus.delivery.review.dto.DeliveredWorkFeedbackDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class DeliveredWorkFeedbackService {
    private final ProductItemQuery items;
    private final ProductReferenceQuery references;
    private final DeliveredWorkFeedbackRepository ledger;
    private final PracticeVersions practices;
    private final CurrentDeveloperLookup developer;
    private final ResultFactsQuery results;
    private final ResultVisibilityPolicy visibility;

    @Transactional(readOnly = true)
    public DeliveredWorkFeedbackDTO get(long ws, String url) {
        var item = items.atUrl(ws, url);
        if (item.isEmpty()) return new DeliveredWorkFeedbackDTO(null, List.of());
        var ref = references
                .items(ws, List.of(item.get().itemId()))
                .get(item.get().itemId());
        var account = developer.currentDeveloperId();
        if (account.isEmpty()) return new DeliveredWorkFeedbackDTO(ref, List.of());
        var pieces = ledger.delivered(ws, account.get(), item.get().itemId());
        var ids = pieces.stream()
                .map(DeliveredWorkFeedbackRepository.DeliveredRow::getId)
                .toList();
        List<DeliveredWorkFeedbackRepository.CopyRow> copies = ids.isEmpty() ? List.of() : ledger.copies(ws, ids);
        return new DeliveredWorkFeedbackDTO(
                ref, DeliveredWorkFeedbackRepository.describe(pieces, copies, shownPractices(ws, ids)));
    }

    /**
     * The checked versions behind each piece, for the pieces of which every result may still be shown. The answer of
     * Practices lists them by slug, so each piece keeps that order.
     */
    private Map<UUID, List<VersionFacts>> shownPractices(long ws, List<UUID> pieces) {
        if (pieces.isEmpty()) return Map.of();
        var basis = ledger.basis(ws, pieces);
        if (basis.isEmpty()) return Map.of();
        var resultIds = basis.stream()
                .map(DeliveredWorkFeedbackRepository.BasisRow::getResultId)
                .distinct()
                .toList();
        var allowed = visibility.permitsHistory(
                ws, results.facts(ws, resultIds), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var versions = practices.versions(
                ws,
                basis.stream()
                        .map(DeliveredWorkFeedbackRepository.BasisRow::getVersionId)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet()));
        Map<UUID, List<VersionFacts>> shown = new HashMap<>();
        basis.stream()
                .collect(Collectors.groupingBy(DeliveredWorkFeedbackRepository.BasisRow::getFeedbackId))
                .forEach((feedback, rows) -> {
                    if (!rows.stream().allMatch(row -> allowed.contains(row.getResultId()))) return;
                    var checked = rows.stream()
                            .map(DeliveredWorkFeedbackRepository.BasisRow::getVersionId)
                            .filter(Objects::nonNull)
                            .collect(Collectors.toSet());
                    shown.put(
                            feedback,
                            versions.values().stream()
                                    .filter(version -> checked.contains(version.id()))
                                    .toList());
                });
        return shown;
    }
}

package de.tum.cit.aet.hephaestus.reviews.agent.context;

import de.tum.cit.aet.hephaestus.work.agent.context.CaptureConsentRefusedException;
import de.tum.cit.aet.hephaestus.work.agent.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemSource;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Captures the evidence of a reviewed item from the one source that owns it, and indexes the job folder. */
@Component
public class ItemEvidenceCapture {
    private final List<ItemSource> itemSources;
    private final ClasspathSourceCatalogRegistry catalogs;
    private final JobFolderIndexBuilder manifests;

    public ItemEvidenceCapture(
            List<ItemSource> itemSources, ClasspathSourceCatalogRegistry catalogs, JobFolderIndexBuilder manifests) {
        this.itemSources = List.copyOf(itemSources);
        this.catalogs = catalogs;
        this.manifests = manifests;
    }

    /**
     * Captures one source. A consent refusal names that source, so the caller can withhold only the practices that read
     * it. The item's source owns every other failure.
     */
    private static CaptureContribution captured(
            ItemSource owner, ItemSnapshot item, CaptureRequest request, SourceKind kind, Set<SourceKind> permitted) {
        try {
            return owner.capture(
                    item,
                    new CaptureRequest(
                            request.reviewId(),
                            request.jobId(),
                            request.attempt(),
                            Set.of(kind),
                            request.sourceContractVersion(),
                            request.scriptContractVersion(),
                            request.scanPaths(),
                            permitted,
                            request.eventId()));
        } catch (RuntimeException failure) {
            var refusal = ItemCaptureException.consentRefusalIn(failure);
            if (refusal == null) {
                throw failure;
            }
            throw new CaptureConsentRefusedException(kind, refusal);
        }
    }

    @SuppressWarnings("ReferenceEquality") // Throwable rejects suppression of the same exception instance.
    public PreparedEvidence prepare(ItemSnapshot item, CaptureRequest request) {
        var matching = itemSources.stream()
                .filter(source -> source.supports(item.item()))
                .toList();
        if (matching.size() != 1)
            throw new IllegalStateException("The item must have exactly one installed capture source");
        var contributions = new LinkedHashMap<SourceKind, CaptureContribution>();
        try {
            var kinds = request.sources().stream()
                    .sorted(Comparator.comparing(SourceKind::value))
                    .toList();
            for (var kind : kinds) {
                if (!catalogs.current().version().value().equals(request.sourceContractVersion())
                        || !catalogs.requireSource(kind)
                                .appliesTo(item.item().kind().value()))
                    throw new IllegalArgumentException("The requested source contract does not match the item");
            }
            var permitted = kinds.stream()
                    .filter(kind -> catalogs.isSourceUsePermitted(kind, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                    .collect(Collectors.toUnmodifiableSet());
            for (var kind : kinds) {
                var contribution = permitted.contains(kind)
                        ? captured(matching.getFirst(), item, request, kind, permitted)
                        : CaptureContribution.unavailable(Set.of(kind), SourceAbsenceReason.GOVERNANCE_NOT_EFFECTIVE);
                contributions.put(kind, contribution);
            }
            return manifests.build(item.item().kind(), contributions);
        } catch (RuntimeException failure) {
            try {
                CaptureContribution.closeAll(List.copyOf(contributions.values()));
            } catch (Exception cleanupFailure) {
                if (failure != cleanupFailure) failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }
}

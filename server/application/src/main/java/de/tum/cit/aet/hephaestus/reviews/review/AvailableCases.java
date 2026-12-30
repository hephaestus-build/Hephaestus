package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Finds the owner's case for a comparison while its access lasts. Any other case is not found. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class AvailableCases {
    private final CaseRows cases;
    private final CaseAccess access;
    private final CaseRepositoryAccess references;

    /** Call only after CaseAccess admits the capture. A reference describes the item today, not the saved copy. */
    Optional<SavedCaseDTO> saved(CaseAccess.Capture capture) {
        return cases.saved(capture)
                .map(row -> shown(capture.workspace(), List.of(row)).getFirst());
    }

    List<SavedCaseDTO> shown(long ws, List<CaseRows.Listed> admitted) {
        if (admitted.isEmpty()) return List.of();
        var items = references.items(
                ws,
                admitted.stream()
                        .map(row -> Objects.requireNonNull(row.data()).item())
                        .distinct()
                        .toList());
        return admitted.stream()
                .map(row -> {
                    var capture = Objects.requireNonNull(row.data());
                    return row.dto(reference(capture, items.get(capture.item())));
                })
                .toList();
    }

    private static ProviderReference reference(
            CaseAccess.Capture capture, ProductReferenceQuery.@Nullable ReferencedItem item) {
        var connection = capture.dependencies().connection();
        if (item == null
                || !item.active()
                || connection == null
                || item.ref().workspaceId() != capture.workspace()
                || !connection.equals(item.ref().connectionId())
                || !capture.dependencies().kind().equals(item.ref().kind().value())
                || !(item.reference().reference() instanceof ProviderReference.Visible visible)
                || !"AVAILABLE".equals(visible.availability())
                || !connection.toString().equals(visible.origin().sourceKey())
                || !visible.origin().provider().equals(item.ref().sourceTool())) return ProviderReference.UNAVAILABLE;
        return visible;
    }

    CaseAccess.Capture forTrial(long ws, long owner, UUID ref) {
        return cases.findForTrial(ws, owner, ref)
                .filter(c -> access.check(c, false) == CaseAccess.Access.AVAILABLE)
                .orElseThrow(AvailableCases::unknown);
    }

    CaseAccess.Capture require(long ws, long owner, UUID ref) {
        return cases.find(ws, owner, ref)
                .filter(c -> access.check(c, false) == CaseAccess.Access.AVAILABLE)
                .orElseThrow(AvailableCases::unknown);
    }

    static EntityNotFoundException unknown() {
        return new EntityNotFoundException("We could not find this case or comparison.");
    }
}

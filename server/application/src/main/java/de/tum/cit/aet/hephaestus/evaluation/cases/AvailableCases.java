package de.tum.cit.aet.hephaestus.evaluation.cases;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedCaseDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialCases;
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
class AvailableCases implements TrialCases {
    private final CaseRows cases;
    private final CaseAccess access;
    private final CaseRepositoryAccess references;

    /** Call only after CaseAccess admits the case. A reference describes the item today, not the saved copy. */
    Optional<SavedCaseDTO> saved(CaseAccess.SavedCase savedCase) {
        return cases.saved(savedCase)
                .map(row -> shown(savedCase.workspace(), List.of(row)).getFirst());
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
                    var savedCase = Objects.requireNonNull(row.data());
                    return row.dto(reference(savedCase, items.get(savedCase.item())));
                })
                .toList();
    }

    private static ProviderReference reference(
            CaseAccess.SavedCase savedCase, ProductReferenceQuery.@Nullable ReferencedItem item) {
        var connection = savedCase.dependencies().connection();
        if (item == null
                || !item.active()
                || connection == null
                || item.ref().workspaceId() != savedCase.workspace()
                || !connection.equals(item.ref().connectionId())
                || !savedCase.dependencies().kind().equals(item.ref().kind().value())
                || !(item.reference().reference() instanceof ProviderReference.Visible visible)
                || !"AVAILABLE".equals(visible.availability())
                || !connection.toString().equals(visible.origin().sourceKey())
                || !visible.origin().provider().equals(item.ref().sourceTool())) return ProviderReference.UNAVAILABLE;
        return visible;
    }

    @Override
    public Optional<Availability> availability(long ws, long owner, UUID id, long item, String version) {
        return cases.findForTrial(ws, owner, id)
                .filter(c -> c.item() == item && c.version().equals(version))
                .flatMap(c -> switch (access.check(c, false)) {
                    case AVAILABLE -> Optional.of(new Availability(c.expiresAt(), false));
                    case PAUSED -> Optional.of(new Availability(c.expiresAt(), true));
                    case ENDED, DISCUSSION_CHANGED -> Optional.empty();
                });
    }

    @Override
    public SavedCase forTrial(long ws, long owner, UUID id) {
        return trial(admitted(cases.findForTrial(ws, owner, id)));
    }

    @Override
    public SavedCase require(long ws, long owner, UUID id) {
        return trial(admitted(cases.find(ws, owner, id)));
    }

    @Override
    public SavedCaseDTO report(long ws, long owner, UUID id) {
        return saved(admitted(cases.find(ws, owner, id))).orElseThrow(TrialCases::unknown);
    }

    @Override
    public Optional<Material> material(SavedCase savedCase) {
        return cases.material(savedCase);
    }

    private CaseAccess.SavedCase admitted(Optional<CaseAccess.SavedCase> row) {
        return row.filter(c -> access.check(c, false) == CaseAccess.Access.AVAILABLE)
                .orElseThrow(TrialCases::unknown);
    }

    private static SavedCase trial(CaseAccess.SavedCase c) {
        var deps = c.dependencies();
        return new SavedCase(
                c.id(),
                c.workspace(),
                c.account(),
                c.item(),
                c.version(),
                deps.practiceId(),
                deps.kind(),
                deps.limitations());
    }
}

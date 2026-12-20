package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.List;

/** The authorization of one loaded result: the list check of {@link EvidenceAuthorization} for that result alone. */
public final class ResultPermits {
    private ResultPermits() {}

    /** Whether the result may be used for the purpose. A result that has no id is never permitted. */
    public static boolean permits(
            EvidenceAuthorization authorization, long workspaceId, Result result, SourceUsePurpose purpose) {
        return result.getId() != null
                && authorization
                        .permitsAll(workspaceId, List.of(result.facts()), purpose)
                        .contains(result.getId());
    }
}

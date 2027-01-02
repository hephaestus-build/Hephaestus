package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import org.jspecify.annotations.Nullable;

/** Breaks the rule of {@code ModelCallBoundaryArchTest} from the package of {@link ReviewOperations}. */
public final class KeyReaderBesideReviewOperations {
    @Nullable
    String ofACredential(LlmModelResolver.ProviderCredential credential) {
        return credential.apiKey();
    }
}

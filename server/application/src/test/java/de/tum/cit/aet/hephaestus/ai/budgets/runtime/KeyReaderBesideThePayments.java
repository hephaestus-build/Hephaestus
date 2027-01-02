package de.tum.cit.aet.hephaestus.ai.budgets.runtime;

import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import org.jspecify.annotations.Nullable;

/** Breaks the rules of {@code ModelCallBoundaryArchTest} from the package of {@link RuntimePayments}. */
public final class KeyReaderBesideThePayments {
    @Nullable
    String ofACredential(LlmModelResolver.ProviderCredential credential) {
        return credential.apiKey();
    }

    String ofAPermission(ModelPermission.Key key) {
        return key.value();
    }
}

package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import org.jspecify.annotations.Nullable;

/** The person's own AI choice, read live by review admission, conversation admission and the model proxy. */
public interface MemberAiPreferences {
    Decision forDeveloper(long developerId);

    record Decision(@Nullable AiChoice choice) {
        /** False only after No AI. A missing choice stops no team review, and starts no personal processing. */
        public boolean permitsAi() {
            return !AiModelScope.WORKSPACE.models(choice).isEmpty();
        }
    }
}

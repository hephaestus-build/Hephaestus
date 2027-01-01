package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitAddressRules;
import java.util.Set;
import org.springframework.stereotype.Component;

/** The addresses that coding tools of no provider write. */
@Component
public class ToolAddressRules implements CommitAddressRules {
    private static final Set<String> TOOLS = Set.of(
            "noreply@anthropic.com",
            "noreply@openai.com",
            "codex@openai.com",
            "cursoragent@cursor.com",
            "noreply@coderabbit.ai");

    @Override
    public boolean isWebCommitter(String address) {
        return false;
    }

    @Override
    public boolean isTool(String address) {
        return TOOLS.contains(address);
    }
}

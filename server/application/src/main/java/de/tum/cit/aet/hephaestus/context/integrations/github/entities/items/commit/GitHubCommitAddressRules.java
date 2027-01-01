package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit;

import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitAddressRules;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class GitHubCommitAddressRules implements CommitAddressRules {
    private static final Set<String> TOOLS = Set.of(
            "copilot@github.com",
            "github-actions@github.com",
            // Copilot has user accounts, so its addresses do not have the form of an app.
            "175728472+copilot@users.noreply.github.com",
            "198982749+copilot@users.noreply.github.com",
            "223556219+copilot@users.noreply.github.com");

    /** The address that GitHub gives to an app. Brackets are reserved for apps: no person can have such a login. */
    private static final Pattern APP = Pattern.compile("(?:\\d+\\+)?[a-z0-9-]+\\[bot]@users\\.noreply\\.github\\.com");

    @Override
    public boolean isWebCommitter(String address) {
        return address.equals("noreply@github.com");
    }

    @Override
    public boolean isTool(String address) {
        return TOOLS.contains(address) || APP.matcher(address).matches();
    }
}

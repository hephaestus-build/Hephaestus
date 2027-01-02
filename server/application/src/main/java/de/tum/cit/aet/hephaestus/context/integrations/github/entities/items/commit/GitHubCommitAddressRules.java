package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitAddressRules;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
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

    /** Matches {@code 12345+username@users.noreply.github.com}. Eighteen digits always fit a {@code long}. */
    private static final Pattern GITHUB_NOREPLY_PATTERN =
            Pattern.compile("^([1-9]\\d{0,17})\\+[^@]+@users\\.noreply\\.github\\.com$", Pattern.CASE_INSENSITIVE);

    @Override
    public boolean isWebCommitter(String address) {
        return address.equals("noreply@github.com");
    }

    @Override
    public boolean isTool(String address) {
        return TOOLS.contains(address) || APP.matcher(address).matches();
    }

    @Override
    public @Nullable Account account(String address) {
        Long id = extractNativeIdFromNoreply(address);
        return id == null ? null : new Account(IdentityProviderType.GITHUB, id);
    }

    /**
     * Extracts the GitHub account id from a noreply email address.
     *
     * @param email the email to parse
     * @return the account id, or {@code null} if the email is no noreply address with an account id
     */
    @Nullable
    public static Long extractNativeIdFromNoreply(String email) {
        var matcher = GITHUB_NOREPLY_PATTERN.matcher(email);
        return matcher.matches() ? Long.valueOf(matcher.group(1)) : null;
    }
}

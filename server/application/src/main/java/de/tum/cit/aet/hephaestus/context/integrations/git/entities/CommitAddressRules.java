package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Tool addresses can appear in any clone. An account number has meaning only on the host that issued it. */
public interface CommitAddressRules {
    /** Whether this is the committer of a commit that somebody made on the provider's website: the server. */
    boolean isWebCommitter(String address);

    /** Whether an app or a tool writes this address. */
    boolean isTool(String address);

    record Account(IdentityProviderType host, long id) {}

    default @Nullable Account account(String address) {
        return null;
    }

    static @Nullable Account accountOf(List<CommitAddressRules> rules, String address) {
        for (var rule : rules) {
            var account = rule.account(address);
            if (account != null) return account;
        }
        return null;
    }
}

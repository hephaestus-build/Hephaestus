package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Resolves git commit author and committer identities to database {@link ProviderUser} records, on one provider.
 * <p>
 * A commit's email is whatever its author typed, so this class never infers a person from it. It accepts only:
 * <ol>
 *   <li>The email stored on exactly one user of the provider.</li>
 *   <li>An address with a stable account id that the host recognizes. A released login can belong to somebody else.</li>
 *   <li>A login that the provider itself reported, through {@link #resolveByLogin}.</li>
 * </ol>
 * Anything else stays unlinked: an unlinked commit is safe, a wrong link is a false claim about a person.
 */
@Component
@RequiredArgsConstructor
public class CommitAuthorResolver {

    private final List<CommitAddressRules> addresses;
    private final ProviderUserRepository userRepository;
    private final ErasedScmPeople erased;

    /**
     * Resolve a user's database ID by email, including a host-specific account address.
     * Scoped to a specific provider to avoid cross-provider ambiguity.
     *
     * @param email      the git author/committer email
     * @param serverId the provider to scope the lookup to
     * @return the user's database ID, or {@code null} if no match is found
     */
    @Nullable
    public Long resolveByEmail(@Nullable String email, Long serverId, IdentityProviderType type) {
        if (email == null || email.isBlank()) {
            return null;
        }
        List<ProviderUser> users = userRepository.findAllByEmailAndServerId(email, serverId);
        if (users.size() == 1) {
            return users.get(0).getId();
        }
        if (!users.isEmpty()) {
            return null;
        }
        var account = CommitAddressRules.accountOf(addresses, email);
        if (account == null || account.host() != type || erased.erased(serverId, account.id())) return null;
        return userRepository
                .findIdByNativeIdAndServerId(account.id(), serverId)
                .orElse(null);
    }

    /**
     * Resolve a user's database ID by login (username).
     * Scoped to a specific provider to avoid cross-provider ambiguity.
     *
     * @param login      the username (e.g., from webhook {@code CommitUser.username})
     * @param serverId the provider to scope the lookup to
     * @return the user's database ID, or {@code null} if not found
     */
    @Nullable
    public Long resolveByLogin(@Nullable String login, @Nullable Long serverId) {
        if (login == null || login.isBlank()) {
            return null;
        }
        if (serverId != null) {
            return userRepository
                    .findByLoginAndServerId(login, serverId)
                    .map(ProviderUser::getId)
                    .orElse(null);
        }
        return userRepository.findByLogin(login).map(ProviderUser::getId).orElse(null);
    }
}

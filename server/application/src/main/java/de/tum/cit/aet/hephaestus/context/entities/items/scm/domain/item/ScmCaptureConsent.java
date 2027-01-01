package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.cache.SnapshotMemo;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** People who decline AI keep their words out of other people's work. A blocked account cannot be reviewed. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmCaptureConsent {
    private final PersonIdentityResolver identities;
    private final People accounts;
    private final Removals removals;
    private final IdentityProviderLookup providers;

    /** Reuse a person's decision only for the same read-only snapshot. */
    private final SnapshotMemo<PersonIdentity, Decision> decisions = new SnapshotMemo<>(Decision.class);

    private enum Decision {
        PERMITTED,
        /** An administrator blocked the account. */
        BLOCKED,
        REFUSED,
        /** The identity's links name more than one account: it refuses, and no copy is recorded against it. */
        CONFLICTED,
        ERASED
    }

    /**
     * One person whose content a capture exports: the native identity privacy decides by, and the identity a copy of
     * their content is recorded under. A retained occasion stores both, so it needs no mirror row of the person.
     */
    public record Contributor(PersonIdentity identity, PersonCopyIdentity copy) {
        static Contributor of(ProviderUser user, IdentityProviderLookup.Provider provider) {
            String key = Long.toString(user.getNativeId());
            return new Contributor(
                    new PersonIdentity(provider.id(), key, null),
                    new PersonCopyIdentity(provider.type().name(), provider.id(), key, null));
        }
    }

    /** Names {@code users} as contributors, with one read of their providers. */
    public Function<ProviderUser, Contributor> contributorsFor(Collection<ProviderUser> users) {
        var ids = users.stream().map(ProviderUser::getServerId).collect(Collectors.toSet());
        if (ids.contains(null))
            throw new ItemCaptureException(
                    ItemCaptureCode.STORED_RECORD_INVALID, "Contributor provider identity is unavailable");
        var instances = providers.requireByIds(ids);
        return user -> Contributor.of(user, Objects.requireNonNull(instances.get(user.getServerId())));
    }

    /** Whether AI may read this person's words in the work of others, such as in a label; it records no copy. */
    public boolean mayRead(ProviderUser user, IdentityProviderLookup.Provider provider) {
        return provider.id() == user.getServerId() && mayRead(Contributor.of(user, provider));
    }

    public boolean permitsChange(Contributor contributor) {
        return decision(contributor) == Decision.PERMITTED;
    }

    public boolean mayRead(Contributor contributor) {
        var decision = decision(contributor);
        return decision == Decision.PERMITTED || decision == Decision.BLOCKED;
    }

    private Decision decision(Contributor contributor) {
        return decisions.get(contributor.identity(), () -> decide(contributor.identity()));
    }

    private Decision decide(PersonIdentity identity) {
        if (removals.isRemoved(identity.serverId(), identity.subject(), null)) return Decision.ERASED;
        Optional<Long> accountId;
        try {
            accountId = identities.accountFor(identity);
        } catch (ResponseStatusException conflict) {
            if (conflict.getStatusCode().value() == HttpStatus.CONFLICT.value()) return Decision.CONFLICTED;
            throw conflict;
        }
        if (accountId.isEmpty()) return Decision.PERMITTED;
        var found = accounts.find(accountId.orElseThrow());
        if (found.isEmpty()) return Decision.ERASED;
        var account = found.orElseThrow();
        if (removals.removedAccounts(Set.of(account.id())).contains(account.id())
                || account.status() == Account.Status.DELETING
                || account.status() == Account.Status.DELETED) return Decision.ERASED;
        if (account.aiChoice() == AiChoice.NO_AI) return Decision.REFUSED;
        return account.status() == Account.Status.BLOCKED ? Decision.BLOCKED : Decision.PERMITTED;
    }
}

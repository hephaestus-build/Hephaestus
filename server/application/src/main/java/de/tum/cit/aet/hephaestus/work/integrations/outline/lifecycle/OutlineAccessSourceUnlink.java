package de.tum.cit.aet.hephaestus.work.integrations.outline.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery.IdentityView;
import de.tum.cit.aet.hephaestus.accounts.event.AccountSecurityChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.identity.OutlinePersonSubjects;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The lists of who can open a collection hold only people who linked their Outline account. A person who ends the
 * link leaves each list in the same transaction, also while Outline is off and no sync replaces the lists.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class OutlineAccessSourceUnlink {
    private final AccountIdentityQuery identities;
    private final OutlinePersonSubjects subjects;
    private final OutlineCollectionRepository collections;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onUnlink(AccountSecurityChangedEvent event) {
        if (event.kind() != AccountSecurityChangedEvent.Kind.IDENTITY_UNLINKED) return;
        long account = event.accountId();
        // The event names no link. A link that ended stays on its account, so each ended one is taken out again.
        Set<PersonIdentity> active = identities.activeLinksForAccount(account).stream()
                .map(OutlineAccessSourceUnlink::identity)
                .collect(Collectors.toSet());
        List<PersonIdentity> ended =
                identities.linksForAccounts(List.of(account)).getOrDefault(account, List.of()).stream()
                        .map(OutlineAccessSourceUnlink::identity)
                        .filter(identity -> !active.contains(identity))
                        .distinct()
                        .toList();
        for (var at : subjects.of(ended))
            collections.forgetAccessSubject(at.workspaceId(), at.connectionId(), at.subject());
    }

    private static PersonIdentity identity(IdentityView link) {
        return PersonIdentity.of(link.providerId(), link.providerUserKey(), link.providerTeamId());
    }
}

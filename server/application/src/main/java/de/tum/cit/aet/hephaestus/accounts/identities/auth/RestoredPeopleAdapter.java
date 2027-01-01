package de.tum.cit.aet.hephaestus.accounts.identities.auth;

import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountJoining;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredPeople;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class RestoredPeopleAdapter implements RestoredPeople {

    private final PeopleRegistryService people;
    private final AccountRepository accounts;
    private final IdentityRepository identities;

    @Override
    @Transactional(readOnly = true)
    public Owners ownersOf(long accountId, List<PersonIdentity> addresses, @Nullable Instant linkedAt) {
        Set<Long> reached = new LinkedHashSet<>();
        boolean otherPerson = false;
        for (var link : links(addresses).toList()) {
            long owner = ownerOf(link);
            boolean include = switch (AccountJoining.recovery(accountId, owner, linkedAt, link.getLinkedAt())) {
                case INCLUDE -> true;
                case EXCLUDE -> false;
                case CHECK_UNCLAIMED -> accounts.neverClaimed(owner);
            };
            if (include) reached.add(owner);
            else otherPerson = true;
        }
        return new Owners(List.copyOf(reached), otherPerson);
    }

    @Override
    @Transactional
    public Optional<Long> newAccountFor(PersonIdentity identity, @Nullable Instant linkedAt) {
        return people.ensureUnnamed(identity, linkedAt).account();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean linkedByAnotherAfter(Instant linkedAt, List<PersonIdentity> addresses, @Nullable Long accountId) {
        return links(addresses)
                .anyMatch(link ->
                        link.getLinkedAt().isAfter(linkedAt) && (accountId == null || ownerOf(link) != accountId));
    }

    private Stream<Identity> links(List<PersonIdentity> addresses) {
        return addresses.stream()
                .flatMap(address ->
                        identities
                                .findByExactKey(address.serverId(), address.subject(), address.providerTeamId())
                                .stream()
                                .limit(1));
    }

    private static long ownerOf(Identity link) {
        return Objects.requireNonNull(link.getAccount().getId());
    }

    @Override
    @Transactional(readOnly = true)
    public boolean neverClaimed(long accountId) {
        return accounts.neverClaimed(accountId);
    }
}

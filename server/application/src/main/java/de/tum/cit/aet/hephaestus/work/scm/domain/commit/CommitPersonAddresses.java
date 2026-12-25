package de.tum.cit.aet.hephaestus.work.scm.domain.commit;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAddresses;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The addresses by which a commit that is read later can name a person without their account. */
@Component
@RequiredArgsConstructor
class CommitPersonAddresses implements PersonAddresses {
    private final CommitErasureRepository erasures;
    private final List<CommitAddressRules> rules;

    @Override
    public Map<Long, Set<String>> onlyOf(PersonScope person) {
        var users = person.userIds();
        if (users.isEmpty()) return Map.of();
        return erasures.addressesOf(users).stream()
                .filter(held -> isOnlyOf(users, held.getProviderId(), held.getAddress()))
                .collect(Collectors.groupingBy(
                        CommitErasureRepository.UserAddress::getProviderId,
                        Collectors.mapping(CommitErasureRepository.UserAddress::getAddress, Collectors.toSet())));
    }

    /**
     * Whether a commit with this address, and without an account, can only mean the person of these users. A numeric
     * noreply address names its account by itself, so it is none of these.
     */
    boolean isOnlyOf(Collection<Long> users, long providerId, String address) {
        String lower = address.toLowerCase(Locale.ROOT);
        return rules.stream().noneMatch(rule -> rule.isWebCommitter(lower) || rule.isTool(lower))
                && CommitAuthorResolver.extractNativeIdFromNoreply(address) == null
                && !erasures.hasAnotherOwner(providerId, address, users);
    }
}

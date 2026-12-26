package de.tum.cit.aet.hephaestus.work.scm.domain.commit;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasedAddresses;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAddresses;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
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
    private final ErasedAddresses erasedAddresses;
    private final List<CommitAddressRules> rules;

    @Override
    public Map<Long, Set<String>> onlyOf(PersonScope person) {
        var users = person.userIds();
        if (users.isEmpty()) return Map.of();
        return erasures.addressesOf(users).stream()
                .filter(held -> isNobodyElses(held.getProviderId(), held.getAddress()))
                .collect(Collectors.groupingBy(
                        CommitErasureRepository.UserAddress::getProviderId,
                        Collectors.mapping(CommitErasureRepository.UserAddress::getAddress, Collectors.toSet())));
    }

    /**
     * Whether this address, on a commit without an account, can only mean somebody who is erased. A numeric noreply
     * address names its account by itself, so it is none of these.
     */
    boolean isNobodyElses(long providerId, String address) {
        String lower = address.toLowerCase(Locale.ROOT);
        return rules.stream().noneMatch(rule -> rule.isWebCommitter(lower) || rule.isTool(lower))
                && CommitAuthorResolver.extractNativeIdFromNoreply(address) == null
                && erasedAddresses.rowsOfSameProvider(providerId).stream()
                        .noneMatch(row -> erasures.heldBySomeoneNotErased(row, address));
    }
}

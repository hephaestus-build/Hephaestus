package de.tum.cit.aet.hephaestus.context.integrations.git.commit;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasedAddresses;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAddresses;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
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

    private final ErasedAddresses erasedAddresses;
    private final Removals removals;

    boolean erased(long serverId, String email) {
        Long subject = CommitAuthorResolver.extractNativeIdFromNoreply(email);
        if (subject != null) return removals.isRemoved(serverId, subject.toString(), null);
        return erasedAddresses.isErased(serverId, email) && isNobodyElses(serverId, email);
    }

    @Override
    public Map<Long, Set<String>> onlyOf(PersonScope person) {
        var users = person.userIds();
        if (users.isEmpty()) return Map.of();
        return erasures.addressesOf(users).stream()
                .filter(held -> isNobodyElses(held.getServerId(), held.getAddress()))
                .collect(Collectors.groupingBy(
                        CommitErasureRepository.UserAddress::getServerId,
                        Collectors.mapping(CommitErasureRepository.UserAddress::getAddress, Collectors.toSet())));
    }

    /**
     * Whether this address, on a commit without an account, can only mean somebody who is erased. A numeric noreply
     * address names its account by itself, so it is none of these.
     */
    boolean isNobodyElses(long serverId, String address) {
        String lower = address.toLowerCase(Locale.ROOT);
        return rules.stream().noneMatch(rule -> rule.isWebCommitter(lower) || rule.isTool(lower))
                && CommitAuthorResolver.extractNativeIdFromNoreply(address) == null
                && !erasures.heldBySomeoneNotErased(serverId, address);
    }
}

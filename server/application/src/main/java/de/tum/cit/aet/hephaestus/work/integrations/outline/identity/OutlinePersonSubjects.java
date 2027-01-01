package de.tum.cit.aet.hephaestus.work.integrations.outline.identity;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Who a person is at each Outline connection, in any state. A document names its connection and stores the subjects. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class OutlinePersonSubjects {
    private final IdentityProviderLookup providers;
    private final Outline sources;

    public record At(long workspaceId, long connectionId, String subject) {}

    /** An identity without a team is the same person in each team of its server. */
    public List<At> of(PersonScope person) {
        var byServer = person.identities().stream()
                .filter(identity -> providers
                        .findById(identity.providerId())
                        .filter(provider -> provider.type() == IdentityProviderType.OUTLINE)
                        .isPresent())
                .collect(Collectors.groupingBy(PersonIdentity::providerId));
        return sources.at(byServer.keySet()).stream()
                .flatMap(source -> at(source, byServer).stream())
                .toList();
    }

    private static List<At> at(Server source, Map<Long, List<PersonIdentity>> byServer) {
        if (source.serverId() == null) return List.of();
        return byServer.getOrDefault(source.serverId(), List.of()).stream()
                .filter(identity -> identity.providerTeamId().isEmpty()
                        || identity.providerTeamId().equals(source.providerTeamId()))
                .map(identity -> new At(source.workspaceId(), source.connectionId(), identity.subject()))
                .distinct()
                .toList();
    }
}

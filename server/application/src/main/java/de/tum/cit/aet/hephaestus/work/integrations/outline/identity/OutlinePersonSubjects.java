package de.tum.cit.aet.hephaestus.work.integrations.outline.identity;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Who a person is at each Outline connection, in any state. A document names its connection and stores the subjects. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class OutlinePersonSubjects {
    /** The JSON of {@link #of} as rows {@code i}, for native SQL. */
    public static final String ROWS = """
            jsonb_to_recordset(CAST(:subjects AS jsonb)) AS i("workspaceId" bigint,"connectionId" bigint,subject text)
            """;

    private final IdentityProviderLookup providers;
    private final Outline sources;

    public record At(long workspaceId, long connectionId, String origin, String team, String subject) {}

    /** An identity without a team is the same person in each team of its server. */
    public List<At> of(PersonScope person) {
        return of(person.identities());
    }

    public List<At> of(Collection<PersonIdentity> identities) {
        Map<String, List<PersonIdentity>> byOrigin = identities.stream()
                .flatMap(identity -> origin(identity).map(origin -> Map.entry(origin, identity)).stream())
                .collect(Collectors.groupingBy(
                        Map.Entry::getKey, Collectors.mapping(Map.Entry::getValue, Collectors.toList())));
        return sources.at(byOrigin.keySet()).stream()
                .flatMap(source -> at(source, byOrigin).stream())
                .toList();
    }

    /** The same canonical origin that a connection stores. */
    public Optional<String> origin(PersonIdentity identity) {
        return providers
                .findById(identity.providerId())
                .filter(provider -> provider.type() == IdentityProviderType.OUTLINE)
                .flatMap(provider -> ScmOrigin.of(provider.serverUrl()));
    }

    private static List<At> at(Server source, Map<String, List<PersonIdentity>> byOrigin) {
        String origin = source.origin();
        if (origin == null) return List.of();
        return byOrigin.getOrDefault(origin, List.of()).stream()
                .filter(identity -> identity.providerTeamId().isEmpty()
                        || identity.providerTeamId().equals(source.providerTeamId()))
                .map(identity -> new At(
                        source.workspaceId(),
                        source.connectionId(),
                        origin,
                        source.providerTeamId(),
                        identity.subject()))
                .distinct()
                .toList();
    }
}

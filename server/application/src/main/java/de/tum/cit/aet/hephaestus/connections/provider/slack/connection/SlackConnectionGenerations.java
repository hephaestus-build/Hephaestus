package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAuthorizations;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAuthorizations.Authorization;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.BindingGenerations;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class SlackConnectionGenerations implements BindingGenerations {

    private final ConnectionAuthorizations authorizations;

    @Override
    public Hold<ActiveBinding> holdActive(long workspaceId, long connectionId) {
        return switch (authorizations.holdActive(workspaceId, IntegrationKind.SLACK, connectionId)) {
            case Hold.Held<Authorization>(var held) ->
                new Hold.Held<>(new ActiveBinding(held.providerAccountId(), held.generation()));
            case Hold.Missing<Authorization> _ -> new Hold.Missing<>();
            case Hold.Busy<Authorization> _ -> new Hold.Busy<>();
        };
    }
}

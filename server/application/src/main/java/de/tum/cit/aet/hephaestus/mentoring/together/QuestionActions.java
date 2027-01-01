package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.actions.action.IntegrationActions;
import de.tum.cit.aet.hephaestus.actions.action.IntegrationActions.Source;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ObservedItems;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class QuestionActions implements IntegrationActions.Authority {
    static final String AUTHORITY = "question";
    private final ConnectionClients clients;
    private final SessionDeliveries deliveries;
    private final ObservedItems items;

    @Override
    public String name() {
        return AUTHORITY;
    }

    @Override
    public ConnectionClient client(Principal owner) {
        return clients.open(owner);
    }

    @Override
    public boolean answering(Source source) {
        var owner = source.owner();
        return deliveries.answering(
                owner.workspace(),
                Long.parseLong(source.requireItem()),
                owner.connection(),
                UUID.fromString(source.decision()),
                source.cause().id());
    }

    @Override
    public boolean hold(Source source) {
        if (source.undo()) return true;
        var owner = source.owner();
        long item = Long.parseLong(source.requireItem());
        return items.holdForAction(owner, item) && answering(source);
    }
}

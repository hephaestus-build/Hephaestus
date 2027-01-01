package de.tum.cit.aet.hephaestus.mentoring.conversations;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceAddress;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Where a person opens their conversation in the web app. */
@Component
@RequiredArgsConstructor
public class ConversationAddress {
    private final Workspaces workspaces;
    private final WorkspaceAddress addresses;

    public String of(long workspaceId) {
        var slug = workspaces.find(workspaceId).orElseThrow().slug();
        return addresses.of(slug) + "/conversation";
    }

    /** The conversation at one message. */
    public String of(long workspaceId, UUID message) {
        return of(workspaceId) + "?entry=" + message;
    }
}

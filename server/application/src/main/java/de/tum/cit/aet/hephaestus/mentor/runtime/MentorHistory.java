package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.mentor.export.MentorAccountErasure;
import de.tum.cit.aet.hephaestus.mentor.export.MentorContent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipPageQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class MentorHistory implements MentorContent, MentorAccountErasure, WorkspacePurgeContributor {
    private final MentorAbsorption absorption;
    private final ObjectProvider<RuntimeClient> clients;
    private final WorkspaceMemberships memberships;
    private final MembershipPageQuery people;
    private final ApplicationEventPublisher events;

    @Override
    public List<Section> sections(long accountId, ObjectMapper mapper) {
        var result = mapper.createArrayNode();
        for (long workspace : memberships.workspaceIds(accountId)) {
            if (!people.isCurrentMember(workspace, accountId)) continue;
            absorption.check(workspace, accountId);
            var client = requireClient();
            String cursor = null;
            do {
                var body = MentorOperations.owner(accountId, "owner")
                        .put("op", "export")
                        .put("generation", 1);
                if (cursor != null) body.put("cursor", cursor);
                var reply = client.post(
                        "control",
                        workspace,
                        "mentor:" + accountId,
                        "account:" + accountId,
                        1,
                        "PERSONAL",
                        "export",
                        body);
                var page = reply.required("value");
                if (!reply.required("ok").asBoolean()
                        || !"finished".equals(page.required("state").asString())
                        || !page.required("rows").isArray())
                    throw new IllegalStateException("Incomplete conversation export");
                if (!page.required("rows").isEmpty())
                    result.addObject().put("workspace", workspace).set("rows", page.required("rows"));
                String next = page.path("cursor").asString(null);
                if (next != null && next.equals(cursor))
                    throw new IllegalStateException("Nonadvancing conversation export");
                cursor = next;
            } while (cursor != null);
            absorption.check(workspace, accountId);
        }
        return List.of(new Section(PortableField.MENTOR_HISTORY, result.isEmpty() ? mapper.nullNode() : result));
    }

    public record EraseHistory(long workspaceId, long accountId) {}

    // Include people who left. An inactive membership prevents a read but does not remove the person's rows.
    @Override
    public void eraseAccount(long accountId) {
        for (long workspace : memberships.workspaceIds(accountId))
            events.publishEvent(new EraseHistory(workspace, accountId));
    }

    @Override
    public int getOrder() {
        return -151;
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        for (long account : people.accountIdsEverJoined(workspaceId))
            events.publishEvent(new EraseHistory(workspaceId, account));
    }

    private RuntimeClient requireClient() {
        var client = clients.getIfAvailable();
        if (client == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        return client;
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void erase(EraseHistory event) {
        long account = event.accountId();
        var body = MentorOperations.owner(account, "owner").put("op", "erase").put("generation", 1);
        var reply = requireClient()
                .post("control", event.workspaceId(), "mentor:" + account, "system", 1, "PERSONAL", "erase", body);
        if (!reply.required("ok").asBoolean()
                || !"canceled".equals(reply.required("value").required("state").asString()))
            throw new IllegalStateException("The runtime has not erased the conversation.");
    }
}

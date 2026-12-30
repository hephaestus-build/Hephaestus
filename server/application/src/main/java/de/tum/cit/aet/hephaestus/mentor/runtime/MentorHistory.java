package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.mentor.export.MentorAccountErasure;
import de.tum.cit.aet.hephaestus.mentor.export.MentorContent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipPageQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class MentorHistory implements MentorContent, MentorAccountErasure, WorkspacePurgeContributor {
    private final MentorAbsorption absorption;
    private final MentorRuntime runtime;
    private final WorkspaceMemberships memberships;
    private final MembershipPageQuery people;
    private final ApplicationEventPublisher events;

    @Override
    public List<Section> sections(long accountId, ObjectMapper mapper) {
        var result = mapper.createArrayNode();
        for (long workspace : memberships.workspaceIds(accountId)) {
            if (!people.isCurrentMember(workspace, accountId)) continue;
            absorption.check(workspace, accountId);
            var client = runtime.requireClient();
            String cursor = null;
            do {
                var body = MentorOperations.body(workspace, accountId)
                        .put("op", "export")
                        .put("generation", 1);
                if (cursor != null) body.put("cursor", cursor);
                var reply = client.post(
                        "control",
                        workspace,
                        MentorOperations.owner(workspace, accountId),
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

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void erase(EraseHistory event) {
        long account = event.accountId();
        long workspace = event.workspaceId();
        var body = MentorOperations.body(workspace, account).put("op", "erase").put("generation", 1);
        var reply = runtime.requireClient()
                .post(
                        "control",
                        workspace,
                        MentorOperations.owner(workspace, account),
                        "system",
                        1,
                        "PERSONAL",
                        "erase",
                        body);
        if (!reply.required("ok").asBoolean()
                || !"canceled".equals(reply.required("value").required("state").asString()))
            throw new IllegalStateException("The runtime has not erased the conversation.");
    }
}

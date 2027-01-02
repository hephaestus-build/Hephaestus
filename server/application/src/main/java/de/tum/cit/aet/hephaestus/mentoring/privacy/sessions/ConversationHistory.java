package de.tum.cit.aet.hephaestus.mentoring.privacy.sessions;

import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.mentoring.privacy.export.ConversationAccountErasure;
import de.tum.cit.aet.hephaestus.mentoring.privacy.export.ConversationContent;
import de.tum.cit.aet.hephaestus.mentoring.sessions.CopyEnds;
import de.tum.cit.aet.hephaestus.mentoring.sessions.OpenEnds;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionAbsorption;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionRuntime;
import de.tum.cit.aet.hephaestus.mentoring.sessions.SessionRecordRepository;
import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;

/**
 * Exports and erases the stores of sessions. The rows of {@code session} name them, not the memberships: a store
 * outlives a membership.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@ErasesColumns("session.account_id")
@RequiredArgsConstructor
public class ConversationHistory implements ConversationContent, ConversationAccountErasure {
    private final PersonalSessionAbsorption absorption;
    private final PersonalSessionRuntime runtime;
    private final SessionRecordRepository sessions;
    private final OwnerScope owners;
    private final ApplicationEventPublisher events;
    private final CopyEnds copies;
    private final OpenEnds ends;

    /** A person who left a workspace still gets their own conversations there. */
    @Override
    public List<Section> sections(long accountId, ObjectMapper mapper) {
        owners.ofJob(accountId);
        String gone = sessions.copiesGone(accountId);
        var result = mapper.createArrayNode();
        for (var session : sessions.findByAccountIdOrderByAddress(accountId)) {
            // A history that is still on its way would arrive after this personal session was told.
            absorption.check(session.getWorkspaceId(), accountId);
            copies.beforeExport(session);
            var told = ends.tell(session);
            export(session.getWorkspaceId(), accountId, result);
            if (ends.cameAfter(session, told)) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        // An erasure that came while the pages were read can have words in them.
        if (!gone.equals(sessions.copiesGone(accountId)))
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        return List.of(new Section(PortableField.CONVERSATION_HISTORY, result.isEmpty() ? mapper.nullNode() : result));
    }

    private void export(long workspace, long account, ArrayNode result) {
        var client = runtime.requireClient();
        String cursor = null;
        do {
            var body = PersonalSessionOperations.body(workspace, account)
                    .put("op", "export")
                    .put("generation", 1);
            if (cursor != null) body.put("cursor", cursor);
            var reply = client.post(
                    "control",
                    workspace,
                    PersonalSessionOperations.owner(workspace, account),
                    "account:" + account,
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
        absorption.check(workspace, account);
    }

    /**
     * The transaction that removes the row of a session stores this publication. It then names the store, until the
     * runtime has confirmed that the store is erased.
     */
    public record EraseSession(
            long workspaceId, @ContentFree String address) {}

    @Override
    public void eraseAccount(long accountId) {
        owners.ofJob(accountId);
        for (var session : sessions.findByAccountIdOrderByAddress(accountId))
            events.publishEvent(new EraseSession(session.getWorkspaceId(), session.getAddress()));
        sessions.deleteByAccountId(accountId);
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void erase(EraseSession event) {
        String address = event.address();
        // An export that was being built when the row went can have read the session before.
        Long account = Sessions.personOf(event.workspaceId(), address);
        if (account != null) copies.endExports(account);
        var reply = runtime.requireClient()
                .post(
                        "control",
                        event.workspaceId(),
                        "session:" + address,
                        "system",
                        "erase",
                        PersonalSessionOperations.body(address)
                                .put("op", "erase")
                                .put("generation", 1));
        if (!reply.required("ok").asBoolean()
                || !"canceled".equals(reply.required("value").required("state").asString()))
            throw new IllegalStateException("The runtime has not erased the session.");
    }
}

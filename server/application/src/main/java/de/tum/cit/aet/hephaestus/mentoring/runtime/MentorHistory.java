package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentoring.export.MentorAccountErasure;
import de.tum.cit.aet.hephaestus.mentoring.export.MentorContent;
import de.tum.cit.aet.hephaestus.mentoring.runtime.ToolDisconnects.DeleteAgain;
import de.tum.cit.aet.hephaestus.mentoring.runtime.ToolDisconnects.ForgetLooks;
import de.tum.cit.aet.hephaestus.mentoring.runtime.ToolDisconnects.ForgetMessage;
import de.tum.cit.aet.hephaestus.mentoring.runtime.ToolDisconnects.ForgetTool;
import de.tum.cit.aet.hephaestus.mentoring.together.SessionSubject;
import de.tum.cit.aet.hephaestus.mentoring.together.Sessions;
import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
import de.tum.cit.aet.hephaestus.platform.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.contract.ResultsErased;
import de.tum.cit.aet.hephaestus.work.evidence.ItemsErased;
import de.tum.cit.aet.hephaestus.work.evidence.PersonWorkErased;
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
public class MentorHistory implements MentorContent, MentorAccountErasure {
    private final MentorAbsorption absorption;
    private final MentorRuntime runtime;
    private final SessionRecordRepository sessions;
    private final OwnerScope owners;
    private final ApplicationEventPublisher events;
    private final CopyEnds copies;
    private final EventPublicationStore publications;

    /** What a Mentor must still hear. The mark of an end can miss a row that somebody else held. */
    private static final List<Class<?>> ENDS = List.of(
            ForgetTool.class,
            ForgetMessage.class,
            ForgetLooks.class,
            DeleteAgain.class,
            ResultsErased.class,
            PersonWorkErased.class,
            ItemsErased.class,
            SessionSubject.class);

    /** A person who left a workspace still gets their own conversations there. */
    @Override
    public List<Section> sections(long accountId, ObjectMapper mapper) {
        owners.ofJob(accountId);
        String gone = sessions.copiesGone(accountId);
        var result = mapper.createArrayNode();
        for (var session : sessions.findByAccountIdOrderByAddress(accountId)) {
            copies.beforeExport(session);
            export(session.getWorkspaceId(), accountId, result);
        }
        // An erasure that came while the pages were read can have words in them.
        if (!gone.equals(sessions.copiesGone(accountId)))
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        return List.of(new Section(PortableField.MENTOR_HISTORY, result.isEmpty() ? mapper.nullNode() : result));
    }

    private void export(long workspace, long account, ArrayNode result) {
        check(workspace, account);
        var client = runtime.requireClient();
        String cursor = null;
        do {
            var body = MentorOperations.body(workspace, account)
                    .put("op", "export")
                    .put("generation", 1);
            if (cursor != null) body.put("cursor", cursor);
            var reply = client.post(
                    "control",
                    workspace,
                    MentorOperations.owner(workspace, account),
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
        check(workspace, account);
    }

    /** No export is complete, or free of what was erased, while a Mentor has not heard of it. */
    private void check(long workspace, long account) {
        absorption.check(workspace, account);
        if (publications.hasOpen(workspace, ENDS)) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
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
                        MentorOperations.body(address).put("op", "erase").put("generation", 1));
        if (!reply.required("ok").asBoolean()
                || !"canceled".equals(reply.required("value").required("state").asString()))
            throw new IllegalStateException("The runtime has not erased the session.");
    }
}

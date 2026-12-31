package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExportSources;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentoring.together.SessionMessageRemoved;
import de.tum.cit.aet.hephaestus.mentoring.together.SessionWords;
import de.tum.cit.aet.hephaestus.mentoring.together.Sessions;
import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.contract.ResultsErased;
import de.tum.cit.aet.hephaestus.work.evidence.ItemsErased;
import de.tum.cit.aet.hephaestus.work.evidence.PersonWorkErased;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongFunction;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Tells the sessions of a workspace that a source ended. After a tool is disconnected, each Mentor ends what its person
 * wrote over that connection. After a message without a known sender is deleted, the Mentor that has it ends it. After an
 * erasure of what a tool could show, of results, or of what a person wrote, each session ends what it wrote after a look
 * at it.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class ToolDisconnects {
    private final MentorRuntime runtime;
    private final SessionRecordRepository sessions;
    private final OwnerScope owners;
    private final ExportSources exports;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final CopyEnds copies;
    private final SessionWords words;
    private final MentorAbsorption absorption;

    /** What a person writes after {@code at}, over a later connection to the same tool, stays. */
    public record ForgetTool(
            UUID id, long workspaceId, @ContentFree String connection, Instant at) {}

    /** Nobody can say who wrote the deleted message, so each Mentor hears of it. */
    public record ForgetMessage(
            UUID id,
            long workspaceId,
            @ContentFree String connection,
            @ContentFree String channel,
            @ContentFree String message,
            Instant at) {}

    /**
     * What a session wrote after a look in this time can repeat the source.
     *
     * @param to the end of this time, or null when it ends as the sessions are told
     * @param items the items that are gone, or null when nobody can say which look showed the source
     */
    public record ForgetLooks(
            UUID id,
            long workspaceId,
            Instant from,
            @Nullable Instant to,
            @Nullable Set<Long> items) {}

    /** A restore brought back what the person deleted in their own conversation. */
    public record DeleteAgain(
            UUID id,
            long workspaceId,
            @ContentFree String mentor,
            @ContentFree String conversation,
            @ContentFree @Nullable String message,
            Instant through) {}

    /**
     * A restore brought back a conversation, or one message of it, that the person had deleted. The recovery has no
     * transaction, and without one the publication would reach no listener.
     */
    public void deleteAgain(
            long workspaceId, long accountId, String conversation, @Nullable String message, Instant through) {
        transactions.executeWithoutResult(status -> {
            owners.ofJob(accountId);
            // A restore can also bring back an export that holds the deleted text.
            exports.changed(accountId);
            events.publishEvent(new DeleteAgain(
                    UUID.randomUUID(),
                    workspaceId,
                    Sessions.mentor(workspaceId, accountId),
                    conversation,
                    message,
                    through));
        });
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void forget(DeleteAgain event) {
        var input =
                JsonNodeFactory.instance.objectNode().put("kind", "deleted").put("conversation", event.conversation());
        if (event.message() != null) input.put("message", event.message());
        tell(
                event.workspaceId(),
                of -> sessions.findMentors(of).stream()
                        .filter(event.mentor()::equals)
                        .toList(),
                event.id(),
                event.through(),
                input);
    }

    /** Ends what people wrote over a tool that is disconnected now. {@code connection} is the one that messages name. */
    public void forgetTool(long workspace, String connection) {
        forgetTool(workspace, connection, clock.instant());
    }

    /** A restore repeats the end of a connection with its recorded time. */
    public void forgetTool(long workspace, String connection, Instant at) {
        // The runtime can be away for hours, so the ready exports do not wait for the Mentors.
        copies.withdrawExports(workspace);
        events.publishEvent(new ForgetTool(UUID.randomUUID(), workspace, connection, at));
    }

    /** {@code message} is the id that the tool gave the deleted message in {@code channel}. */
    public void forgetMessage(long workspace, String connection, String channel, String message, Instant at) {
        // Nobody can say in whose export the message is, so this ends each one that can hold it.
        copies.withdrawExports(workspace);
        events.publishEvent(new ForgetMessage(UUID.randomUUID(), workspace, connection, channel, message, at));
    }

    /**
     * Ends what can repeat a source, such as a channel, that a tool showed since {@code from}.
     *
     * @return the end of the time, which a restore repeats with {@link #forgetLooks(long, Instant, Instant)}
     */
    public Instant forgetLooks(long workspace, Instant from) {
        publishLooks(workspace, from, null, null);
        return copies.until();
    }

    public void forgetLooks(long workspace, Instant from, Instant to) {
        publishLooks(workspace, from, to, null);
    }

    /**
     * Ends what can repeat these items. What rests only on other items stays.
     *
     * @return the end of the time, which a restore repeats with {@link #forgetItems(long, Set, Instant, Instant)}
     */
    public Instant forgetItems(long workspace, Set<Long> items, Instant from) {
        publishLooks(workspace, from, null, Set.copyOf(items));
        return copies.until();
    }

    /** As {@link #forgetItems(long, Set, Instant)}, for a restore that repeats an erasure with its recorded time. */
    public void forgetItems(long workspace, Set<Long> items, Instant from, Instant to) {
        publishLooks(workspace, from, to, Set.copyOf(items));
    }

    private void publishLooks(long workspace, Instant from, @Nullable Instant to, @Nullable Set<Long> items) {
        copies.mark(workspace, from, items);
        events.publishEvent(new ForgetLooks(UUID.randomUUID(), workspace, from, to, items));
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void forget(ForgetTool event) {
        var input = JsonNodeFactory.instance.objectNode().put("kind", "forget").put("connection", event.connection());
        each(event.workspaceId(), sessions::findMentors, address -> {
            // An export that was being built at the end can hold the words. No new one is made while this is open.
            endExports(event.workspaceId(), address);
            tell(event.workspaceId(), address, event.id().toString(), event.at(), input);
        });
    }

    /** A ready export of the person can hold the message. */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void forget(SessionMessageRemoved event) {
        Long account = Sessions.personOf(event.workspaceId(), event.session());
        if (account != null) copies.endExports(account);
    }

    /** A ready export of this Mentor can hold what the session ended. */
    private void endExports(long workspace, String address) {
        Long account = transactions.execute(status -> {
            owners.ofWorkspaceJob(workspace);
            return sessions.findByWorkspaceIdAndAddress(workspace, address)
                    .map(SessionRecord::getAccountId)
                    .orElse(null);
        });
        if (account != null) copies.endExports(account);
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void forget(ForgetMessage event) {
        var input = JsonNodeFactory.instance.objectNode().put("kind", "unsaid").put("nativeId", event.message());
        input.putObject("surface")
                .put("kind", "tool")
                .put("connection", event.connection())
                .put("channel", event.channel());
        each(event.workspaceId(), sessions::findMentors, address -> {
            endExports(event.workspaceId(), address);
            tell(event.workspaceId(), address, event.id().toString(), event.at(), input);
        });
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void forget(ForgetLooks event) {
        // The transaction of the erasure can take longer than a look that it must count.
        endLooks(
                event.workspaceId(),
                event.from(),
                Objects.requireNonNullElseGet(event.to(), copies::until),
                event.items());
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void forget(PersonWorkErased event) {
        endLooks(event.workspaceId(), event.since(), copies.until(), null);
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void forget(ItemsErased event) {
        endLooks(
                event.workspaceId(),
                event.since(),
                Objects.requireNonNullElseGet(event.to(), copies::until),
                event.items());
    }

    /**
     * Any session can have read of a result: in its own look, or in the words of another session. The time ends when the
     * erasure is told, so a look that was open at the commit counts too.
     */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void forget(ResultsErased event) {
        endLooks(event.workspaceId(), event.since(), copies.until(), event.items());
    }

    /**
     * No session may read the old words on a plan after it has ended its own. A session can write new ones until it is
     * told, so they go once more at the end.
     */
    private void endLooks(long workspace, Instant from, Instant to, @Nullable Set<Long> items) {
        words.forget(workspace);
        each(workspace, sessions::findAddresses, address -> copies.end(workspace, address, from, to, items));
        words.forget(workspace);
    }

    private void tell(long workspace, LongFunction<List<String>> addresses, UUID id, Instant at, ObjectNode input) {
        each(workspace, addresses, address -> tell(workspace, address, id.toString(), at, input));
    }

    private void each(long workspace, LongFunction<List<String>> addresses, Consumer<String> act) {
        var done = new HashSet<String>();
        ResponseStatusException open = null;
        // An account claim can move a history to another Mentor meanwhile, so the rows are read until none is new.
        var there = read(workspace, addresses);
        while (!done.containsAll(there)) {
            for (String address : there) {
                if (!done.add(address)) continue;
                try {
                    Long person = Sessions.personOf(workspace, address);
                    // A history that is still on its way to this Mentor would arrive after it was told.
                    if (person != null) absorption.check(workspace, person);
                    act.accept(address);
                } catch (ResponseStatusException failure) {
                    // A busy session does not hold up the others. The publication stays open for it.
                    open = failure;
                }
            }
            there = read(workspace, addresses);
        }
        // The Mentor that took in this history can have been told before it arrived, so all are told again.
        if (!there.containsAll(done)) open = new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        if (open != null) throw open;
    }

    private Set<String> read(long workspace, LongFunction<List<String>> addresses) {
        return new LinkedHashSet<>(Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkspaceJob(workspace);
            return addresses.apply(workspace);
        })));
    }

    private void tell(long workspace, String address, String id, Instant at, ObjectNode input) {
        try {
            MentorOperations.tell(runtime.requireClient(), workspace, address, id, at, input);
        } catch (ResponseStatusException failure) {
            if (!MentorOperations.erased(failure)) throw failure;
        }
    }
}

package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationCopies;
import de.tum.cit.aet.hephaestus.context.evidence.ItemsErased;
import de.tum.cit.aet.hephaestus.context.evidence.PersonWorkErased;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.WorkForgotten;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionMessageRemoved;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionWords;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExportSources;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.ChecksErased;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongFunction;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Tells the sessions of a workspace that a source ended. After a tool is disconnected, each personal session ends what its person
 * wrote over that connection. After a message without a known sender is deleted, Hephaestus that has it ends it. After an
 * erasure of what a tool could show, of results, or of what a person wrote, each session ends what it wrote after a look
 * at it. Comments on shared work that rest on what a tool showed go after that.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class ToolDisconnects implements ConversationCopies {
    private final PersonalSessionRuntime runtime;
    private final SessionRecordRepository sessions;
    private final OwnerScope owners;
    private final ExportSources exports;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final CopyEnds copies;
    private final PersonalMessagePlaces places;
    private final SessionWords words;
    private final AnotherLook reviews;
    private final RecurringFeedbackTexts recurring;
    private final PersonalSessionAbsorption absorption;

    /** What a person writes after {@code at}, over a later connection to the same tool, stays. */
    public record ForgetTool(
            UUID id, long workspaceId, @ContentFree String connection, Instant at) {}

    /** Nobody can say who wrote the deleted message, so each personal session hears of it. */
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
     * @param written the items whose words also leave the comments on shared work, and since when each had them
     */
    public record ForgetLooks(
            UUID id,
            long workspaceId,
            Instant from,
            @Nullable Instant to,
            @Nullable Set<Long> items,
            Map<Long, Instant> written) {
        public ForgetLooks {
            // A publication of an earlier release does not have it.
            written = Objects.requireNonNullElse(written, Map.of());
        }
    }

    /** A restore brought back what the person deleted in their own conversation. */
    public record DeleteAgain(
            UUID id,
            long workspaceId,
            @ContentFree String personal,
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
                    Sessions.personal(workspaceId, accountId),
                    conversation,
                    message,
                    through));
        });
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void forget(DeleteAgain event) {
        each(
                event.workspaceId(),
                of -> sessions.findPersonalSessions(of).stream()
                        .filter(event.personal()::equals)
                        .toList(),
                address -> tell(event.workspaceId(), address, event));
    }

    @Override
    public void forgetTool(long workspace, long connection, @Nullable String account) {
        places.erase(new Receiver(workspace, connection));
        if (account != null) forgetTool(workspace, account, clock.instant());
    }

    @Override
    public void forgetTool(long workspace, String connection, Instant at) {
        // The runtime can be away for hours, so the ready exports do not wait for personal sessions.
        copies.withdrawExports(workspace);
        events.publishEvent(new ForgetTool(UUID.randomUUID(), workspace, connection, at));
    }

    @Override
    public void forgetMessage(long workspace, String connection, String channel, String message, Instant at) {
        places.withdraw(workspace, connection, channel, message);
        // Nobody can say in whose export the message is, so this ends each one that can hold it.
        copies.withdrawExports(workspace);
        events.publishEvent(new ForgetMessage(UUID.randomUUID(), workspace, connection, channel, message, at));
    }

    @Override
    public Instant forgetLooks(long workspace, Instant from) {
        return forgetLooks(workspace, from, Map.of());
    }

    @Override
    public Instant forgetLooks(long workspace, Instant from, Map<Long, Instant> written) {
        publishLooks(workspace, from, null, null, written);
        return copies.until();
    }

    @Override
    public void forgetLooks(long workspace, Instant from, Instant to) {
        publishLooks(workspace, from, to, null, Map.of());
    }

    @Override
    public Instant forgetItems(long workspace, Set<Long> items, Instant from) {
        publishLooks(workspace, from, null, Set.copyOf(items), since(items, from));
        return copies.until();
    }

    @Override
    public void forgetItems(long workspace, Set<Long> items, Instant from, Instant to) {
        publishLooks(workspace, from, to, Set.copyOf(items), since(items, from));
    }

    private static Map<Long, Instant> since(Set<Long> items, Instant from) {
        return items.stream().collect(Collectors.toUnmodifiableMap(item -> item, _ -> from));
    }

    private void publishLooks(
            long workspace, Instant from, @Nullable Instant to, @Nullable Set<Long> items, Map<Long, Instant> written) {
        copies.mark(workspace, from, SessionEnds.names(items));
        events.publishEvent(new ForgetLooks(UUID.randomUUID(), workspace, from, to, items, Map.copyOf(written)));
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void forget(ForgetTool event) {
        each(event.workspaceId(), sessions::findPersonalSessions, address -> {
            // An export that was being built at the end can hold the words. No new one is made while this is open.
            endExports(event.workspaceId(), address);
            tell(event.workspaceId(), address, event);
        });
    }

    /** A ready export of the person can hold the message. */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void forget(SessionMessageRemoved event) {
        Long account = Sessions.personOf(event.workspaceId(), event.session());
        if (account != null) copies.endExports(account);
    }

    /** A ready export of this personal session can hold what the session ended. */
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
        each(event.workspaceId(), sessions::findPersonalSessions, address -> {
            endExports(event.workspaceId(), address);
            tell(event.workspaceId(), address, event);
        });
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void forget(ForgetLooks event) {
        // The transaction of the erasure can take longer than a look that it must count.
        Instant to = Objects.requireNonNullElseGet(event.to(), copies::until);
        endLooks(event.workspaceId(), event.from(), to, SessionEnds.names(event.items()));
        takeBack(event.workspaceId(), event.written(), to);
    }

    /** A personal session can save recurring feedback until it is told, so this feedback goes once more at the end. */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void forget(PersonWorkErased event) {
        recurring.forget(event.workspaceId(), event.looked());
        endLooks(event.workspaceId(), event.since(), copies.until(), event.looked());
        recurring.forget(event.workspaceId(), event.looked());
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void forget(ItemsErased event) {
        Instant to = Objects.requireNonNullElseGet(event.to(), copies::until);
        endLooks(event.workspaceId(), event.since(), to, SessionEnds.names(event.items()));
        takeBack(event.workspaceId(), since(event.items(), event.since()), to);
    }

    /** Only after each session ended its own words, so that none of them writes such a comment again. */
    private void takeBack(long workspace, Map<Long, Instant> written, Instant to) {
        if (written.isEmpty()) return;
        transactions.executeWithoutResult(_ -> {
            owners.ofWorkspaceJob(workspace);
            events.publishEvent(new WorkForgotten(UUID.randomUUID(), workspace, written, to));
        });
    }

    /**
     * Any session can have read of a result: in its own look, or in the words of another session. The time ends when the
     * erasure is told, so a look that was open at the commit counts too.
     */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void forget(ChecksErased event) {
        endLooks(event.workspaceId(), event.since(), copies.until(), SessionEnds.names(event.items()));
    }

    /**
     * No session may read the old words on a plan after it has ended its own. A session can write new ones until it is
     * told, so they go once more at the end. The same holds for the questions that a session asks a new review.
     */
    private void endLooks(long workspace, Instant from, Instant to, @Nullable Set<String> items) {
        words.forget(workspace);
        reviews.eraseQuestions(workspace, from, to);
        each(workspace, sessions::findAddresses, address -> copies.end(workspace, address, from, to, items));
        words.forget(workspace);
        reviews.eraseQuestions(workspace, from, to);
    }

    private void each(long workspace, LongFunction<List<String>> addresses, Consumer<String> act) {
        var done = new HashSet<String>();
        ResponseStatusException open = null;
        // An account claim can move a history to another personal session meanwhile, so the rows are read until none is
        // new.
        var there = read(workspace, addresses);
        while (!done.containsAll(there)) {
            for (String address : there) {
                if (!done.add(address)) continue;
                try {
                    Long person = Sessions.personOf(workspace, address);
                    // A history that is still on its way to this personal session would arrive after it was told.
                    if (person != null) absorption.check(workspace, person);
                    act.accept(address);
                } catch (ResponseStatusException failure) {
                    // A busy session does not hold up the others. The publication stays open for it.
                    open = failure;
                }
            }
            there = read(workspace, addresses);
        }
        // Hephaestus that took in this history can have been told before it arrived, so all are told again.
        if (!there.containsAll(done)) open = new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        if (open != null) throw open;
    }

    private Set<String> read(long workspace, LongFunction<List<String>> addresses) {
        return new LinkedHashSet<>(Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkspaceJob(workspace);
            return addresses.apply(workspace);
        })));
    }

    private void tell(long workspace, String address, Object event) {
        SessionEnds.tell(runtime, workspace, address, SessionEnds.of(event, address, copies.until()));
    }
}

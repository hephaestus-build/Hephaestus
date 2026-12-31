package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExportSources;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Ends what a session wrote after a look at something that is erased. The row of the session keeps the time of such
 * looks until the session has confirmed the end. An export reads the row first, so it never holds these words.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class CopyEnds {
    /** A look that began before the erasure commits can still show the source. */
    private static final Duration OPEN_LOOKS = Duration.ofMinutes(5);

    private final MentorRuntime runtime;
    private final SessionRecordRepository sessions;
    private final OwnerScope owners;
    private final ExportSources exports;
    private final TransactionTemplate transactions;
    private final Clock clock;

    /** The end of the time of looks that an erasure of now counts. */
    Instant until() {
        return clock.instant().plus(OPEN_LOOKS);
    }

    /**
     * Marks these sessions while the erasure still runs, and withdraws the ready exports of their people. The runtime can
     * be away now, so this does not ask it. The erasure can have an account as its owner, and it can hold the row of a
     * session or of an export. So the mark has transactions of its own and leaves out a locked row. {@link #end} reaches
     * that one.
     */
    void mark(long workspace, Collection<String> addresses, Instant from) {
        var people = Objects.requireNonNull(alone().execute(status -> {
            owners.ofWorkspaceJob(workspace);
            sessions.markCopies(workspace, addresses.toArray(String[]::new), micros(from), micros(until()));
            return sessions.findPeople(workspace, addresses);
        }));
        people.forEach(account -> alone().executeWithoutResult(status -> {
            owners.ofJob(account);
            exports.withdrawReady(account);
        }));
    }

    void markAll(long workspace, Instant from) {
        mark(
                workspace,
                Objects.requireNonNull(alone().execute(status -> {
                    owners.ofWorkspaceJob(workspace);
                    return sessions.findAddresses(workspace);
                })),
                from);
    }

    private TransactionTemplate alone() {
        var alone = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        alone.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return alone;
    }

    /**
     * Tells the session. An export that was being built at the mark can have read the session before it, so the exports of
     * its person end first, also while the runtime is away. A later export reads the mark.
     */
    void end(long workspace, String address, Instant from, Instant to) {
        Optional<SessionRecord> marked = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkspaceJob(workspace);
            sessions.markCopiesOf(workspace, address, micros(from), micros(to));
            return sessions.findByWorkspaceIdAndAddress(workspace, address);
        }));
        marked.ifPresent(session -> {
            Long account = session.getAccountId();
            if (account != null) endExports(account);
            tell(session);
            transactions.executeWithoutResult(status -> {
                if (account == null) owners.ofWorkspaceJob(workspace);
                else owners.ofJob(account);
                sessions.confirmCopies(
                        workspace,
                        address,
                        Objects.requireNonNull(session.getCopiesGoneFrom()),
                        Objects.requireNonNull(session.getCopiesGoneTo()));
            });
        });
    }

    void endExports(long account) {
        transactions.executeWithoutResult(status -> {
            owners.ofJob(account);
            exports.changed(account);
        });
    }

    /** The mark stays. Only {@link #end} removes it, after the exports that did not read it have ended. */
    void beforeExport(SessionRecord session) {
        if (session.getCopiesGoneFrom() != null) tell(session);
    }

    /** The same time has the same id, so the session takes a repetition only once. */
    private void tell(SessionRecord session) {
        String address = session.getAddress();
        var to = Objects.requireNonNull(session.getCopiesGoneTo());
        String from = Objects.requireNonNull(session.getCopiesGoneFrom()).toString();
        String id = UUID.nameUUIDFromBytes((address + " " + from + " " + to).getBytes(StandardCharsets.UTF_8))
                .toString();
        var input = JsonNodeFactory.instance
                .objectNode()
                .put("kind", "uncopy")
                .put("from", from)
                .put("to", to.toString());
        try {
            MentorOperations.tell(runtime.requireClient(), session.getWorkspaceId(), address, id, to, input);
        } catch (ResponseStatusException failure) {
            if (!MentorOperations.erased(failure)) throw failure;
        }
    }

    /** What the database keeps of a time. */
    private static Instant micros(Instant at) {
        return at.truncatedTo(ChronoUnit.MICROS);
    }
}

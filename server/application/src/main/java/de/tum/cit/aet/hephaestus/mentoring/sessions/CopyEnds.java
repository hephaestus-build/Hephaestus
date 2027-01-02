package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExportSources;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Ends what a session wrote after a look at something that is erased. The row of the session keeps the time of such
 * looks until the session has confirmed the end. An export reads the row first, so it never holds these words.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class CopyEnds {
    /** A look that began before the erasure commits can still show the source. */
    private static final Duration OPEN_LOOKS = Duration.ofMinutes(5);

    private final PersonalSessionRuntime runtime;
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
     *
     * @param items the {@link Looked names} of what the looks showed, or null for every look. A look that names nothing always
     *     counts
     */
    void mark(long workspace, Instant from, @Nullable Set<String> items) {
        alone().executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace);
            sessions.markCopies(
                    workspace,
                    sessions.findAddresses(workspace).toArray(String[]::new),
                    micros(from),
                    micros(until()),
                    array(items));
        });
        withdrawExports(workspace);
    }

    /**
     * Withdraws the ready exports of everyone with a personal session in the workspace, also while the runtime is away. The caller
     * can hold any lock: this has transactions of its own and leaves out a locked export. {@link #endExports} waits for it.
     */
    public void withdrawExports(long workspace) {
        List<Long> people = Objects.requireNonNull(alone().execute(status -> {
            owners.ofWorkspaceJob(workspace);
            return sessions.findPeople(workspace);
        }));
        people.forEach(account -> alone().executeWithoutResult(status -> {
            owners.ofJob(account);
            exports.withdrawReady(account);
        }));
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
    void end(long workspace, String address, Instant from, Instant to, @Nullable Set<String> items) {
        Optional<SessionRecord> marked = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkspaceJob(workspace);
            sessions.markCopiesOf(workspace, address, micros(from), micros(to), array(items));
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
                        Objects.requireNonNull(session.getCopiesGoneTo()),
                        items(session));
            });
        });
    }

    public void endExports(long account) {
        transactions.executeWithoutResult(status -> {
            owners.ofJob(account);
            exports.changed(account);
        });
    }

    /** The mark stays. Only {@link #end} removes it, after the exports that did not read it have ended. */
    public void beforeExport(SessionRecord session) {
        if (session.getCopiesGoneFrom() != null) tell(session);
    }

    private void tell(SessionRecord session) {
        var items = items(session);
        SessionEnds.tell(
                runtime,
                session.getWorkspaceId(),
                session.getAddress(),
                SessionEnds.uncopy(
                        Objects.requireNonNull(session.getCopiesGoneFrom()),
                        Objects.requireNonNull(session.getCopiesGoneTo()),
                        items.length == 0 ? null : Arrays.asList(items)));
    }

    /** The items in the row, or none for every look. */
    private static String[] items(SessionRecord session) {
        var items = session.getCopiesGoneItems();
        return items == null ? new String[0] : items;
    }

    private static String[] array(@Nullable Set<String> items) {
        if (items != null && items.isEmpty()) throw new IllegalArgumentException("No item to end");
        return items == null ? new String[0] : items.stream().sorted().toArray(String[]::new);
    }

    /** What the database keeps of a time. */
    private static Instant micros(Instant at) {
        return at.truncatedTo(ChronoUnit.MICROS);
    }
}

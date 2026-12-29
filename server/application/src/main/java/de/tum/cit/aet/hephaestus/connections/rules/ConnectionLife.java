package de.tum.cit.aet.hephaestus.connections.rules;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The life of a connection: when it starts, what its end does, and when its data goes. The caller reads the values under
 * its locks and carries out the decision.
 */
public final class ConnectionLife {
    private ConnectionLife() {}

    /**
     * A connection as it is stored.
     *
     * @param neverConnected whether the transaction that asks creates it
     * @param generation     rises whenever the connection starts or ends
     * @param eraseAfter     when the data of an ended connection may go; null if none waits
     */
    public record Facts(
            boolean active,
            boolean neverConnected,
            long generation,
            @Nullable Instant eraseAfter) {
        /** Whether the connection ended and its data is still stored. */
        public boolean dataWaits() {
            return eraseAfter != null;
        }
    }

    /** What a request to connect does. */
    public sealed interface Connect {
        /** The request changes nothing. */
        record AlreadyActive() implements Connect {}

        /** The connection ended, and nobody checked the account and the credential at the provider again. */
        record NeedsCheck() implements Connect {}

        /**
         * @param again     whether the connection was active before
         * @param keepsData whether the data of its earlier life stays, which a restore has to know
         */
        record Start(boolean again, boolean keepsData) implements Connect {}
    }

    /** The caller decided about the life that it read. A connection that ended and came back is another one. */
    public record ChangedSinceRead() implements Connect, End {}

    /** Why a connection ends. A date says when its data may go. Without one, no later step erases data. */
    public sealed interface Ending {
        /** An admin's disconnect. */
        record Disconnected(Instant now) implements Ending {}

        /** An admin's disconnect of a tool that keeps no credential and creates nothing at the provider. */
        record ReaderDisconnected(Instant now) implements Ending {}

        /** The restored connection had ended before, and its removal at the provider is still to do. */
        record DisconnectedBeforeRestore(Instant eraseAfter) implements Ending {}

        /** Nothing is left to remove at the provider, for example because it took the access away. */
        record CredentialRefused(Instant eraseAfter) implements Ending {}

        /** The caller erases the data with the end. */
        record Erased() implements Ending {}

        record RemovedAtProvider() implements Ending {}

        /** The workspace uses another connection now. */
        record Replaced() implements Ending {}
    }

    /** What a request to end does. */
    public sealed interface End {
        /**
         * @param eraseSooner    the earlier date that the waiting data gets; null if its date stays
         * @param confirmErasure whether no data waits, so an erasure that ran before is confirmed
         */
        record AlreadyEnded(@Nullable Instant eraseSooner, boolean confirmErasure) implements End {}

        /**
         * @param removeAtProvider whether what the connection installed at the provider is removed
         * @param keepCredential   whether the credential stays until that removal, which needs it
         * @param eraseAfter       when the data may go, recorded for a restore; null if none waits
         * @param removedAtProvider whether the provider ended the connection
         */
        record Finish(
                boolean removeAtProvider,
                boolean keepCredential,
                @Nullable Instant eraseAfter,
                boolean removedAtProvider)
                implements End {
            public boolean accessEnded() {
                return eraseAfter != null || removedAtProvider;
            }
        }
    }

    /** A tool that a workspace connects, such as GitHub. The tools of one family share the rows that an erasure takes. */
    public record Tool(String name, String family) {}

    /** Data of an ended connection that is still stored. */
    public record KeptData(Tool tool, @Nullable String providerAccountId, Instant eraseAfter) {}

    /** Whether kept data lets a connection start. */
    public enum KeptDataAnswer {
        FREE,
        /** The erasure is due, and it would take the data of the new connection too. */
        ERASING,
        /** The data of another account waits for its date. */
        OTHER_ACCOUNT
    }

    /**
     * @param seenGeneration    the life that the caller read
     * @param checkedAtProvider whether the provider confirmed the account and the credential for this request
     */
    public static Connect connect(Facts stored, long seenGeneration, boolean checkedAtProvider) {
        if (stored.active()) return new Connect.AlreadyActive();
        if (stored.generation() != seenGeneration) return new ChangedSinceRead();
        if (!stored.neverConnected() && !checkedAtProvider) return new Connect.NeedsCheck();
        return new Connect.Start(!stored.neverConnected(), stored.dataWaits());
    }

    /**
     * An erasure takes the rows of a whole workspace, so kept data stops a new connection of the same family. The same
     * account keeps its data when it comes back before the date.
     */
    public static KeptDataAnswer besideKeptData(
            List<KeptData> kept, Tool tool, @Nullable String providerAccountId, Instant now) {
        for (KeptData data : kept) {
            if (!data.tool().family().equals(tool.family())) continue;
            if (isDue(data.eraseAfter(), now)) return KeptDataAnswer.ERASING;
            if (!data.tool().equals(tool) || !Objects.equals(data.providerAccountId(), providerAccountId))
                return KeptDataAnswer.OTHER_ACCOUNT;
        }
        return KeptDataAnswer.FREE;
    }

    /** @param seenGeneration the life that the caller read */
    public static End end(Facts stored, long seenGeneration, Ending ending) {
        if (!stored.active()) return new End.AlreadyEnded(eraseSooner(stored, ending), !stored.dataWaits());
        if (stored.generation() != seenGeneration) return new ChangedSinceRead();
        return switch (ending) {
            case Ending.Disconnected(Instant now) -> removeWithTheCredential(now);
            case Ending.DisconnectedBeforeRestore(Instant eraseAfter) -> removeWithTheCredential(eraseAfter);
            case Ending.CredentialRefused(Instant eraseAfter) -> new End.Finish(false, false, eraseAfter, false);
            case Ending.RemovedAtProvider _ -> new End.Finish(true, false, null, true);
            case Ending.Erased _ -> new End.Finish(true, false, null, false);
            case Ending.ReaderDisconnected(Instant now) -> new End.Finish(false, false, now, false);
            case Ending.Replaced _ -> new End.Finish(false, false, null, false);
        };
    }

    private static End removeWithTheCredential(Instant eraseAfter) {
        return new End.Finish(true, true, eraseAfter, false);
    }

    /** An admin does not wait for the date of a connection that its provider removed. */
    private static @Nullable Instant eraseSooner(Facts ended, Ending ending) {
        Instant now;
        if (ending instanceof Ending.Disconnected disconnect) now = disconnect.now();
        else if (ending instanceof Ending.ReaderDisconnected reader) now = reader.now();
        else return null;
        return ended.dataWaits() && !isDue(ended.eraseAfter(), now) ? now : null;
    }

    /**
     * How an admin's disconnect ends the connection. Empty if the instance turned the tool off: only its adapter can
     * remove what the connection installed.
     *
     * @param runsHere    whether this instance runs the tool
     * @param connectable whether a workspace could connect the tool if the instance ran it
     */
    public static Optional<Ending> disconnect(boolean runsHere, boolean connectable, Instant now) {
        if (runsHere) return Optional.of(new Ending.Disconnected(now));
        return connectable ? Optional.empty() : Optional.of(new Ending.ReaderDisconnected(now));
    }

    /** How a connection ends again that a database restore brought back. */
    public static Ending endAgain(Instant eraseAfter, boolean removalOwed) {
        return removalOwed
                ? new Ending.DisconnectedBeforeRestore(eraseAfter)
                : new Ending.CredentialRefused(eraseAfter);
    }

    /** Whether the waiting data of a restored connection takes the date that its end had. */
    public static boolean takesDateOfItsEnd(Facts restored, Instant date) {
        return restored.dataWaits() && !date.equals(restored.eraseAfter());
    }

    /** Whether the waiting data of a restored connection stays until {@code date}, so an admin can connect it again. */
    public static boolean staysLonger(Facts restored, Instant date) {
        return restored.eraseAfter() != null && restored.eraseAfter().isBefore(date);
    }

    /** Whether the date of kept data has come. */
    public static boolean isDue(@Nullable Instant eraseAfter, Instant now) {
        return eraseAfter != null && !eraseAfter.isAfter(now);
    }

    /** Whether the erasure of an ended connection would also take the data of one that is active. */
    public static boolean takesDataOfActive(Tool ended, Collection<Tool> active) {
        return active.stream().anyMatch(tool -> tool.family().equals(ended.family()));
    }
}

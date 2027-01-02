package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Origin;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What happened in a tool on the work that one reader may open. A tool answers once for the whole range, so a page over
 * many places does not ask it for each of them. The core groups the events and decides which people it names.
 */
public interface WorkActivityReader {
    /** Whether the answer can hold work of this tool. A question about another tool then does not ask this one. */
    boolean covers(IntegrationKind tool);

    /** Everything from {@code from}, included, to {@code to}, excluded. The reader's access is applied inside. */
    Found activity(long workspaceId, long accountId, Instant from, Instant to);

    enum History {
        /** Nothing is missing. A quiet place is complete too: its silence is a real zero. */
        COMPLETE,
        /** Something can be missing, so a number can be too low. */
        PARTIAL,
        /** The tool cannot say it. */
        UNKNOWN
    }

    /** Whether the history of every place that this reader may open is stored since then. */
    default History historySince(long workspaceId, long accountId, Instant from) {
        return History.UNKNOWN;
    }

    /**
     * @param incomplete the connections where the tool could not prove the access to all candidates. A refusal is no
     *     gap: such work is not the reader's
     */
    record Found(List<Event> events, Set<Origin> incomplete) {
        public static final Found NOTHING = new Found(List.of(), Set.of());

        public Found {
            events = List.copyOf(events);
            incomplete = Set.copyOf(incomplete);
        }
    }

    /**
     * The latest event of one kind, by one person, on one item and UTC day.
     *
     * @param actor null if the tool does not say who did it
     * @param kind the code of the tool's {@link CountedActivity}
     */
    record Event(ItemRef item, Origin origin, PlaceReader.@Nullable Person actor, String kind, Instant at) {
        public LocalDate day() {
            return LocalDate.ofInstant(at, ZoneOffset.UTC);
        }
    }
}

package de.tum.cit.aet.hephaestus.context.evidence;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders.Purpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Follow;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Matches;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.entities.events.ItemHistory;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The caller supplies the authenticated Review, turn or Case and its retention decision. */
public interface WorkReads {
    Authorized bind(long workspaceId, long connectionId, long accountId, Purpose purpose);

    Matches find(long workspaceId, String provider, long accountId, Purpose purpose, Find query);

    /** Count only confirmed reads. A gap prevents any conclusion about the rest of the revision. */
    record Capture(long opened, Optional<Gap> gap) {}

    /**
     * Invoke outside the event transaction. Retry with the same cause until the provider confirms the revision.
     *
     * @param changes the changed files of an item at its head commit
     */
    Capture captureChanges(long workspaceId, long connectionId, UUID cause, Address changes);

    enum Owner {
        WORK,
        FINDING,
        CASE,
        TRACE
    }

    record Read(Authorized reader, UUID cause, Owner owner, boolean saving) {
        public Read(Authorized reader, UUID cause, Owner owner) {
            this(reader, cause, owner, false);
        }

        public Read {
            if (saving && owner != Owner.CASE) throw new IllegalArgumentException();
        }

        public String referenceKind() {
            return saving ? "SAVING" : owner.name();
        }

        public boolean saved() {
            return owner == Owner.CASE && !saving;
        }
    }

    /** Save the selected item, its directly related work and the links between them. */
    void saveCase(Read read, String kind, String item, String revision);

    /** Verify the projections of saved inputs for both the original audience and the current reader. */
    void requireVisible(Read original, long viewer, Set<UUID> inputs);

    /** Start the trace retention period once the Review or turn has ended. */
    void endTrace(long workspaceId, UUID cause);

    /** Release the references when the owner ends. */
    void release(long workspaceId, Owner kind, UUID ownerId);

    /** What was read at an address: its content, its picture, or the saved versions of the item. */
    enum Form {
        CONTENT,
        PICTURE,
        VERSIONS
    }

    /** A reference names the exact projection that was opened, even when the provider has no version history. */
    record Reference(Address address, UUID object, Form form) {
        public Reference(Address address, UUID object) {
            this(address, object, Form.CONTENT);
        }
    }

    sealed interface Result permits Opened, Unread {}

    record Unread(Gap reason) implements Result, Past {}

    /**
     * Asks what happened to an item, to the parts of one type or to one part.
     *
     * @param after only what happened after this time
     * @param before only what happened before this time
     */
    record History(Address root, Optional<Instant> after, Optional<Instant> before, Page page) {
        public History {
            if (root.field().isPresent() || root.location().isPresent()) throw new IllegalArgumentException();
        }
    }

    sealed interface Past permits Events, Unread {}

    /**
     * The newest events first. This list never proves that something did not happen: a tool can fail to report it, and
     * an event that this reader cannot see is left out.
     *
     * @param since from when on Hephaestus follows the item and keeps its events
     */
    record Events(List<ItemHistory.Event> events, Instant since, Optional<Page> next) implements Past {
        public Events {
            events = List.copyOf(events);
        }
    }

    @SuppressWarnings("ArrayRecordComponent") // Copy the bytes in and out and compare image contents.
    record Image(String mimeType, byte[] data, String sha256) {
        public Image {
            data = data.clone();
        }

        @Override
        public byte[] data() {
            return data.clone();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Image that
                    && mimeType.equals(that.mimeType)
                    && sha256.equals(that.sha256)
                    && Arrays.equals(data, that.data);
        }

        @Override
        public int hashCode() {
            return Objects.hash(mimeType, sha256);
        }
    }

    record Opened(
            Reference reference,
            ItemContent content,
            Optional<Gap> gap,
            Optional<String> missing,
            Optional<Image> image,
            @JsonIgnore List<PersonIdentity> writers)
            implements Result {
        public Opened {
            writers = List.copyOf(writers);
        }

        /** True when this part, or the item for no part, has exactly these words in what was opened. */
        public boolean verifies(ItemContent.@Nullable PartRef part, String quote) {
            if (quote.isBlank()) return false;
            if (part == null)
                return content.fields().entrySet().stream()
                        .anyMatch(field -> quote.equals(field.getValue())
                                || quote.equals(field.getKey() + ": " + field.getValue()));
            return content.part(part).filter(found -> found.says(quote)).isPresent();
        }
    }

    default Candidates find(Read read, Find query) {
        return read.reader().find(query);
    }

    default Candidates search(Read read, Search query) {
        return read.reader().search(query);
    }

    Matches follow(Read read, Follow query);

    Past history(Read read, History query);

    Result open(Read read, Address address);

    /** The picture of a node, an attachment or a file. It is a form of the part, so the reference names the part. */
    Result picture(Read read, Address address);

    /** The item with its saved versions. The answer for an item alone does not list them. */
    Result versions(Read read, Address item);

    Result open(Read read, Reference reference);

    /** Return the version first opened for this part. Refuse if its access has changed. */
    Optional<Reference> previous(Read read, Address address);

    List<Reference> references(Read read);
}

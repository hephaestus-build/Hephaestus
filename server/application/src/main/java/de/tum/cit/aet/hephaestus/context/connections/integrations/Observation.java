package de.tum.cit.aet.hephaestus.context.connections.integrations;

import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** References only. Resolve the writer and the audience again in the receiving connection. */
@NamedInterface(name = "integrations", propagate = false)
public record Observation(
        Kind kind,
        @Nullable String item,
        String state,
        Optional<ProviderVersion> version,
        Optional<String> thread,
        Optional<MessageId> message,
        Optional<MessageId> parent,
        Actor actor,
        Optional<String> subject,
        Optional<Instant> occurredAt,
        Address address,
        Optional<ItemParts.Address> messageAddress) {
    public Observation(
            Kind kind,
            @Nullable String item,
            String state,
            Optional<ProviderVersion> version,
            Optional<String> thread,
            Optional<MessageId> message,
            Optional<MessageId> parent,
            Actor actor,
            Optional<String> subject,
            Optional<Instant> occurredAt,
            Address address) {
        this(
                kind,
                item,
                state,
                version,
                thread,
                message,
                parent,
                actor,
                subject,
                occurredAt,
                address,
                Optional.empty());
    }

    @NamedInterface(name = "integrations", propagate = false)
    public enum Kind {
        OPENED,
        READY,
        VERSION,
        STATE,
        MESSAGE_ADDED,
        MESSAGE_EDITED,
        MESSAGE_REMOVED,
        RESOLVED,
        REOPENED,
        REACTION_ADDED,
        REACTION_REMOVED,
        REVIEW_REQUESTED,
        REQUEST_REMOVED,
        REVIEW_SUBMITTED,
        APPROVAL_WITHDRAWN
    }

    @NamedInterface(name = "integrations", propagate = false)
    public enum Actor {
        PERSON,
        BOT,
        SELF,
        UNKNOWN
    }

    @NamedInterface(name = "integrations", propagate = false)
    public enum Address {
        SHARED,
        MENTION,
        REPLY_TO_US,
        DIRECT,
        PRIVATE_DRAFT
    }

    public Observation {
        messageAddress.ifPresent(part -> {
            if (message.isEmpty()
                    || !part.item().equals(item)
                    || part.member().isEmpty()
                    || part.version().isEmpty())
                throw new IllegalArgumentException("The message address must name a member and version of this item");
        });
        if (address == Address.DIRECT) {
            if (item != null
                    || state.isBlank()
                    || thread.filter(v -> !v.isBlank()).isEmpty()
                    || subject.filter(v -> !v.isBlank()).isEmpty()
                    || message.isEmpty())
                throw new IllegalArgumentException(
                        "A direct message needs a sender, channel and message ID without a work item");
        } else if (item == null || item.isBlank() || state.isBlank())
            throw new IllegalArgumentException("An event needs an item and its observed state");
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record DirectInput(String text, boolean unreadFile) {
        @Override
        public String toString() {
            return "DirectInput[redacted]";
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record DirectMessage(long accountId, Observed source, String team, DirectInput input) {
        public long workspaceId() {
            return source.workspaceId();
        }

        public DirectMessage {
            if (accountId <= 0 || source.event().address() != Address.DIRECT)
                throw new IllegalArgumentException(
                        "Only a linked person's direct message belongs in a private conversation");
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Cause(Requests.Receiver receiver, Optional<String> run, String id, Instant at) {
        public Cause {
            if (id.isBlank() || run.filter(String::isBlank).isPresent())
                throw new IllegalArgumentException("Missing cause or run ID");
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Observed(Cause cause, Optional<DeliveryId> delivery, Observation event) {
        public long workspaceId() {
            return cause.receiver().workspaceId();
        }
    }
}

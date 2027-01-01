package de.tum.cit.aet.hephaestus.connections.integrations;

import java.time.Instant;
import java.util.Optional;

/** References only. Resolve the writer and the audience again in the receiving connection. */
@org.springframework.modulith.NamedInterface(name = "integrations", propagate = false)
public record Observation(
        Kind kind,
        String item,
        String state,
        Optional<String> version,
        Optional<String> thread,
        Optional<String> message,
        Optional<String> parent,
        Actor actor,
        Optional<String> subject,
        Optional<Instant> occurredAt,
        Address address) {
    public enum Kind {
        OPENED,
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

    public enum Actor {
        PERSON,
        BOT,
        SELF,
        UNKNOWN
    }

    public enum Address {
        SHARED,
        MENTION,
        REPLY_TO_US,
        DIRECT,
        PRIVATE_DRAFT
    }

    public Observation {
        if (item.isBlank() || state.isBlank())
            throw new IllegalArgumentException("An event needs an item and its observed state");
    }

    public record Cause(Requests.Receiver receiver, Optional<String> run, String id, Instant at) {
        public Cause {
            if (id.isBlank() || run.filter(String::isBlank).isPresent())
                throw new IllegalArgumentException("Missing cause or run ID");
        }
    }

    public record Observed(Cause cause, Optional<String> delivery, Observation event) {}
}

package de.tum.cit.aet.hephaestus.mentor.spi;

import java.time.Instant;

/**
 * One verified provider event, as the transport hands it over. {@code sourceRef} names the retained provider record; the
 * envelope carries no message text.
 *
 * @param diverted the transport's input guard kept the message's text from the mentor, as for a self-harm message: the
 *     mentor admits none of it, and an edit into such text leaves the open request's question as it was
 */
public record IngressEnvelope(
        IngressKind kind,
        ProviderEventKey eventKey,
        VerifiedActor actor,
        Binding binding,
        Audience audience,
        MessageRef message,
        String sourceRef,
        Instant occurredAt,
        Instant receivedAt,
        boolean diverted) {

    /** An event whose text the input guard let through. */
    public IngressEnvelope(
            IngressKind kind,
            ProviderEventKey eventKey,
            VerifiedActor actor,
            Binding binding,
            Audience audience,
            MessageRef message,
            String sourceRef,
            Instant occurredAt,
            Instant receivedAt) {
        this(kind, eventKey, actor, binding, audience, message, sourceRef, occurredAt, receivedAt, false);
    }
}

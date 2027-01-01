package de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Why a batch ended early: the provider said nothing about the questions that are left. It never uses up the last attempt
 * of a question.
 */
public sealed interface CommitIdentityStop {
    /** Null when the provider replied to the read, also when it refused it, did not find it or could not process it. */
    static @Nullable CommitIdentityStop after(ProviderReply reply, CredentialGeneration credential) {
        return switch (reply) {
            case ProviderReply.Throttled throttled -> new Pause(throttled.until(), credential);
            case ProviderReply.AuthLost _ -> credentialLost();
            case ProviderReply.Failed failed ->
                switch (failed.kind()) {
                    case SERVER, TIMEOUT, RESOURCE_LIMIT -> outage(credential);
                    case CLIENT, UNKNOWN -> null;
                };
            case ProviderReply.Ok _, ProviderReply.NotFound _, ProviderReply.Forbidden _ -> null;
        };
    }

    /**
     * As {@link #after(ProviderReply, CredentialGeneration)}, for a read that ended with {@code failure}. A failure without
     * a reply counts as an outage, also when no request left the server, for example without the key of the GitHub App.
     */
    static @Nullable CommitIdentityStop after(Throwable failure, CredentialGeneration credential) {
        var limited = ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class);
        if (limited != null) return new Pause(limited.until(), credential);
        if (ProviderReply.causeOf(failure, ConnectionEndedException.class) != null
                || ProviderReply.causeOf(failure, CredentialUnreadableException.class) != null
                || ProviderReply.causeOf(failure, MissingCredentialKeyException.class) != null) {
            return credentialLost();
        }
        var refusal = ProviderReply.refusalOf(failure);
        return refusal == null
                ? outage(credential)
                : after(ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now()), credential);
    }

    /**
     * The scope's connection answers nothing now: its credential was replaced, removed or refused or became unreadable, or
     * its installation is paused or gone. Another scope may still answer.
     */
    static CommitIdentityStop credentialLost() {
        return new CredentialLost();
    }

    /** Another read stored this pause before the batch reached its next question. */
    static CommitIdentityStop alreadyStored(Instant until, CredentialGeneration credential) {
        return new Pause(until, credential, Pause.Cause.ALREADY_STORED);
    }

    private static CommitIdentityStop outage(CredentialGeneration credential) {
        return new Pause(Instant.now().plus(ProviderReply.UNNAMED_WAIT), credential, Pause.Cause.OUTAGE);
    }

    /** Whether the read failed for a reason that is not known to concern the whole connection. */
    default boolean isOutage() {
        return this instanceof Pause pause && pause.cause() == Pause.Cause.OUTAGE;
    }

    record CredentialLost() implements CommitIdentityStop {}

    record Pause(Instant until, CredentialGeneration credential, Cause cause) implements CommitIdentityStop {
        public enum Cause {
            THROTTLE,
            /** The read brought no reply about its questions. One repository can cause this on every read. */
            OUTAGE,
            ALREADY_STORED
        }

        public Pause(Instant until, CredentialGeneration credential) {
            this(until, credential, Cause.THROTTLE);
        }
    }
}

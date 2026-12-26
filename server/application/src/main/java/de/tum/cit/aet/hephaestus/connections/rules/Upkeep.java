package de.tum.cit.aet.hephaestus.connections.rules;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The care for a token and for webhooks: when to ask the provider again, and what a failed answer means. The caller
 * reads the values, sends the requests and stores the result.
 */
public final class Upkeep {
    private static final Duration FIRST_WAIT = Duration.ofMinutes(5);
    private static final Duration LONGEST_WAIT = Duration.ofHours(1);

    private Upkeep() {}

    /**
     * A token as it is stored.
     *
     * @param readable   whether the keys of this server can read it
     * @param refused    whether the connection shows that the provider refuses it
     * @param known      whether a look stored when it ends
     * @param generation rises with each new credential
     */
    public record StoredToken(boolean readable, boolean refused, boolean known, long generation) {
        /**
         * Whether the token needs a look before the check of every token.
         *
         * @param seen the generation that this server looked at last; null if it looked at none
         */
        public boolean lookDue(@Nullable Long seen) {
            return readable && (refused || (!known && !Objects.equals(seen, generation)));
        }
    }

    /**
     * What the end of an accepted token asks for.
     *
     * @param expiring whether the connection shows that the token ends soon
     * @param renew    whether to renew it, if nothing holds the renewal back
     */
    public record Expiry(boolean expiring, boolean renew) {
        /**
         * @param expiresAt  the last day; null for a token without an end
         * @param daysBefore how early to renew; zero or less if the tool renews no token
         */
        public static Expiry of(@Nullable LocalDate expiresAt, LocalDate today, int daysBefore) {
            boolean expiring = expiresAt != null && !expiresAt.isAfter(today.plusDays(Math.max(0, daysBefore)));
            return new Expiry(expiring, expiring && daysBefore > 0);
        }
    }

    /**
     * What a look or a renewal without a result means.
     *
     * @param uncertain    whether the provider can have ended the old token, which the change log records
     * @param refused      whether to report that the provider refuses the token
     * @param showExpiring whether to report that the token ends soon. A refusal is reported alone. What the connection
     *                     shows already stays
     */
    public record Failure(boolean uncertain, boolean refused, boolean showExpiring) {
        public static Failure ofLook(boolean refused, boolean expiring) {
            return new Failure(false, refused, !refused && expiring);
        }

        /** The provider can have renewed the token. Only a token that ends soon is renewed. */
        public static Failure ofRenewal(boolean refused) {
            return new Failure(true, refused, !refused);
        }

        /** A limit of the provider stopped the renewal, so the old token stays. */
        public static Failure ofLimitedRenewal() {
            return new Failure(false, false, true);
        }
    }

    /**
     * What a check of webhooks asks about. With another credential or other projects, there is something new to ask.
     *
     * @param generation rises with each new credential
     */
    public record Question(long generation, Set<Long> projects) {
        public Question {
            projects = Set.copyOf(projects);
        }

        /**
         * Whether to check the webhooks before the check of every webhook.
         *
         * @param last        the wait since a check that did not confirm every webhook; null if none waits
         * @param problemOpen whether the connection shows a problem with its webhooks
         * @param complete    whether the connection stores each webhook that it needs, and no other
         */
        public boolean due(@Nullable Waiting last, Instant now, boolean problemOpen, boolean complete) {
            if (last != null) return !equals(last.about()) || !now.isBefore(last.next());
            return problemOpen || !complete;
        }

        /**
         * The wait after a check that did not confirm every webhook. It doubles with each try, up to one hour.
         *
         * @param usable whether the credential can be used. While it is refused, nothing was learned about the webhooks,
         *               so the next credential starts with the first wait
         */
        public Waiting postpone(@Nullable Waiting last, Instant now, boolean usable) {
            int tries = last != null && equals(last.about()) && usable ? last.tries() + 1 : 1;
            // The fifth try reaches the longest wait, and a much longer shift would overflow.
            Duration wait = FIRST_WAIT.multipliedBy(1L << Math.min(tries - 1, 4));
            return new Waiting(this, tries, now.plus(wait.compareTo(LONGEST_WAIT) < 0 ? wait : LONGEST_WAIT));
        }
    }

    public record Waiting(Question about, int tries, Instant next) {}

    /**
     * Whether a connection stores each webhook that it needs, and no other.
     *
     * @param allCurrent whether the adapter of the tool accepts each stored webhook as current
     * @param account    whether one webhook serves the whole account
     * @param projects   the projects with a stored webhook of their own
     */
    public static boolean complete(boolean allCurrent, boolean account, Set<Long> projects, Set<Long> monitored) {
        return allCurrent && (account || (!projects.isEmpty() && projects.equals(monitored)));
    }
}

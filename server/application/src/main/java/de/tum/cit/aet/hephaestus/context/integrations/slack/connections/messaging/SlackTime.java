package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging;

import java.time.Instant;

/** The time that a throttle budget counts, and the wait it takes. A test passes its own virtual time. */
interface SlackTime {

    SlackTime SYSTEM = new SlackTime() {
        @Override
        public long nanoTime() {
            return System.nanoTime();
        }

        @Override
        public Instant now() {
            return Instant.now();
        }

        @Override
        public void sleep(long millis) throws InterruptedException {
            Thread.sleep(millis);
        }
    };

    long nanoTime();

    /** The time of day, in which Slack's client names the end of a wait. */
    Instant now();

    void sleep(long millis) throws InterruptedException;
}

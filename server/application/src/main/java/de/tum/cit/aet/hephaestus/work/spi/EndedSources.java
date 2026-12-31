package de.tum.cit.aet.hephaestus.work.spi;

import java.time.Instant;

/** Ends what Hephaestus keeps of a source of work that ended. The transaction of the caller stores each request. */
public interface EndedSources {
    /** Ends what people wrote over a tool that is disconnected now. {@code connection} is the one that messages name. */
    void forgetTool(long workspace, String connection);

    /**
     * Ends what can repeat a source, such as a channel, that a tool showed since {@code from}.
     *
     * @return the end of the time, which a restore repeats
     */
    Instant forgetLooks(long workspace, Instant from);
}

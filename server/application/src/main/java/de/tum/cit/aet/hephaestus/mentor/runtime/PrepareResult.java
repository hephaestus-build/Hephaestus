package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import java.util.List;

/** What preparing a held attempt did. */
public sealed interface PrepareResult {
    /**
     * The attempt's calls may use {@code route}, frozen now or by an earlier claim of the attempt. {@code packet} holds
     * the kind's own packet sections that this prepare read and recorded; the runner adds the input and assembles it.
     */
    record Prepared(FrozenRoute route, List<ContextPacket.Item> packet) implements PrepareResult {
        public Prepared {
            packet = List.copyOf(packet);
        }
    }

    /** The attempt ended for {@code end}, and the request settled as {@code request}. */
    record Refused(MentorAttempt.EndReason end, MentorRequest.State request) implements PrepareResult {}

    /** The lease was no longer held, or the owner's writes are refused: nothing was written. */
    record Lost() implements PrepareResult {}
}

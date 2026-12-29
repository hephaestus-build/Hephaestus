package de.tum.cit.aet.hephaestus.delivery.scm.feedback;

import de.tum.cit.aet.hephaestus.delivery.scm.feedback.WorkMarkerReader.ReadFailure;
import de.tum.cit.aet.hephaestus.delivery.spi.ScmCommentReplySink.ForeignAnswerException;
import de.tum.cit.aet.hephaestus.delivery.spi.ScmCommentReplySink.Target;
import org.jspecify.annotations.Nullable;

/** Collects the command and our answer across all pages of the provider's comments. */
public final class ReplyScan {
    private final String marker;
    private boolean present;
    private boolean foreign;
    private @Nullable String receipt;

    public ReplyScan(String marker) {
        this.marker = marker;
    }

    public void accept(boolean isCommand, String id, String body, @Nullable Boolean own) {
        if (isCommand) present = true;
        if (!body.stripTrailing().endsWith(marker)) return;
        if (own == null) throw new ReadFailure("unknown-author");
        if (own) receipt = id;
        else foreign = true;
    }

    /** What the pages held. */
    public Target target(String subject, @Nullable String thread) {
        if (receipt == null && foreign) throw new ForeignAnswerException();
        return new Target(subject, thread, present, receipt);
    }
}

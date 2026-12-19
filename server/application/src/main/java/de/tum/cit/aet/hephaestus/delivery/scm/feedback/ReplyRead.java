package de.tum.cit.aet.hephaestus.delivery.scm.feedback;

import de.tum.cit.aet.hephaestus.delivery.spi.ScmCommentReplySink.Target;
import de.tum.cit.aet.hephaestus.work.scm.spi.WorkMarkerReader.ReadFailure;
import org.jspecify.annotations.Nullable;

/** Collects the command and our answer across all pages of the provider's comments. */
public final class ReplyRead {
    private final String command;
    private final String marker;
    private boolean present;
    private @Nullable String receipt;

    public ReplyRead(String command, String marker) {
        this.command = command;
        this.marker = marker;
    }

    public void accept(String commentId, String id, String body, @Nullable Boolean own) {
        if (commentId.equals(command)) present = true;
        if (!body.stripTrailing().endsWith(marker)) return;
        if (own == null) throw new ReadFailure("unknown-author");
        if (own) receipt = id;
    }

    public Target target(String subject, @Nullable String thread) {
        return new Target(subject, thread, present, receipt);
    }
}

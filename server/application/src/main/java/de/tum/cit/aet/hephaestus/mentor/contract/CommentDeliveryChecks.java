package de.tum.cit.aet.hephaestus.mentor.contract;

import java.time.Instant;

public interface CommentDeliveryChecks {
    boolean hasFailedComments(long workspaceId, Instant since, Instant until);

    boolean hasUnconfirmedComments(long workspaceId, Instant since, Instant until);
}

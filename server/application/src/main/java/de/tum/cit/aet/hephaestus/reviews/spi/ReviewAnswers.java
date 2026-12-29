package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Feedback with a current answer open to staff. An answer can refer to several results. */
public interface ReviewAnswers {
    interface Link {
        UUID getResultId();

        UUID getFeedbackId();
    }

    List<Link> matching(long workspaceId, Collection<UUID> resultIds, String signal, int limit);
}

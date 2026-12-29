package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Feedback with a current answer open to staff. An answer can refer to several results. */
public interface ReviewAnswers {
    interface Link {
        UUID getResultId();

        UUID getFeedbackId();

        @Nullable
        Long getItemId();
    }

    List<Link> matching(long workspaceId, long accountId, Collection<UUID> resultIds, String signal, int limit);
}

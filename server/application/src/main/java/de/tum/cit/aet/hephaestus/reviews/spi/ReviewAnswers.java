package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Feedback with a current answer open to staff. An answer can refer to several checks. */
public interface ReviewAnswers {
    interface Link {
        UUID getCheckId();

        UUID getFeedbackId();

        @Nullable
        Long getItemId();
    }

    List<Link> matching(long workspaceId, long accountId, Collection<UUID> checkIds, String signal, int limit);
}

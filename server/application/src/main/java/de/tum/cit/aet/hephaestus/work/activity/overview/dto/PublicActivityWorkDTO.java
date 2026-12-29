package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityDTO.PublicActivityRepositoryDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO.WorkItemType;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.State;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NonNull;

/** One piece of the selected person's published work; no account, author or other participant data. */
public record PublicActivityWorkDTO(
        @NonNull String id,
        @NonNull PublicActivityWorkSummaryDTO work,
        @NonNull List<ActivityActionDTO> actions,
        @NonNull Instant lastOccurredAt) {

    public record PublicActivityWorkSummaryDTO(
            @NonNull WorkItemType type,
            @NonNull ProviderReference reference,
            @NonNull State state,
            @NonNull Boolean isDraft,

            @NonNull PublicActivityRepositoryDTO repository) {
        public PublicActivityWorkSummaryDTO {
            if (reference instanceof ProviderReference.Visible work
                    && "AVAILABLE".equals(work.availability())
                    && work.nativeLabel() != null
                    && repository.reference() instanceof ProviderReference.Visible place
                    && work.place() instanceof ProviderReference.VisiblePlace parent
                    && parent.origin().equals(work.origin())
                    && repository.key().equals(parent.path())
                    && place.origin().provider().equals(work.origin().provider())
                    && Objects.equals(place.origin().host(), work.origin().host())) {
                reference = new ProviderReference.Visible(
                        "AVAILABLE",
                        repository.key() + work.nativeLabel(),
                        work.kind(),
                        place.origin(),
                        work.noun(),
                        work.nativeLabel(),
                        work.title(),
                        null,
                        work.url(),
                        null,
                        null,
                        work.traits(),
                        place.asPlace());
            } else reference = ProviderReference.UNAVAILABLE;
        }
    }
}

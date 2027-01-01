package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.context.queries.WorkItemPageDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.MergeRequestDetailDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** One piece of work at the address of GitLab: what every tool says of its work, and the content of GitLab. */
@Schema(name = "GitLabWorkPage")
record GitLabWorkPageDTO(
        @NonNull WorkItemPageDTO work,
        @NonNull MergeRequestDetailDTO detail,

        @NonNull @Schema(description = "What happened to it, the latest first")
        List<SourceOccurrenceDTO> history,

        @Nullable @Schema(description = "True if older events than the listed ones are stored; absent otherwise")
        Boolean earlier) {}

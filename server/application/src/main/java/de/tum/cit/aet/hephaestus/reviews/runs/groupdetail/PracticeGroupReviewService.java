package de.tum.cit.aet.hephaestus.reviews.runs.groupdetail;

import de.tum.cit.aet.hephaestus.learning.contract.Practices;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.history.OwnReviewFilter;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.PracticeProfileReviewService;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.dto.ProfileReviewDTO;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PracticeGroupReviewService {
    private final Practices practices;
    private final PracticeProfileReviewService reviews;

    public Page<ProfileReviewDTO> list(
            WorkspaceContext ws, String groupSlug, @Nullable String itemKind, @Nullable Instant since, Pageable page) {
        // A group hidden from the standings still has its reviews; only a missing group is not found.
        if (practices.groups(ws.id()).stream().noneMatch(group -> group.slug().equals(groupSlug)))
            throw new EntityNotFoundException("Practice group", groupSlug);
        return reviews.list(
                ws,
                new OwnReviewFilter(itemKind == null ? null : List.of(itemKind), null, groupSlug, null, since, false),
                page);
    }
}

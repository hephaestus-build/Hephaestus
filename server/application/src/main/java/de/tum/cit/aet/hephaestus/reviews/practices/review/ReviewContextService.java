package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.SecurityUtils;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewContextDTO;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewContextService {
    static final String MALFORMED_ADDRESS = "Enter an absolute HTTPS address of an item.";
    static final String NO_WORK_AT_ADDRESS = "This workspace has no reviewed work at this address.";
    private final ProductItemQuery items;
    private final ProductReferenceQuery references;
    private final ReviewRequestService requests;
    private final WorkspaceQueries workspaces;
    private final WorkspaceAccessService access;

    /** Refuses an address that is not an absolute HTTPS address with a host and no credentials. */
    static void requireAddress(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException(MALFORMED_ADDRESS, error);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null)
            throw new IllegalArgumentException(MALFORMED_ADDRESS);
    }

    public ReviewContextDTO resolve(long workspaceId, String url) {
        return find(workspaceId, url).orElseThrow(() -> new EntityNotFoundException(NO_WORK_AT_ADDRESS));
    }

    /** Empty when the workspace has no reviewed work at the address; every failure to find that out propagates. */
    public Optional<ReviewContextDTO> find(long workspaceId, String url) {
        requireAddress(url);
        return items.atUrl(workspaceId, url).map(item -> context(workspaceId, item));
    }

    private ReviewContextDTO context(long workspaceId, ItemRef item) {
        var account = SecurityUtils.getCurrentAccountId().orElseThrow();
        boolean allowed = requests.mayRequest(workspaceId, items.pin(item, null), account);
        return new ReviewContextDTO(
                Long.toString(workspaceId),
                workspaces.findById(workspaceId).orElseThrow().slug(),
                references.items(workspaceId, List.of(item.itemId())).get(item.itemId()),
                allowed,
                // The review details are staff reads of personal records, which elevation does not open.
                access.isAdminWithoutElevation(),
                allowed ? null : "Only the author or an assignee, or a workspace admin, can request this review.");
    }
}

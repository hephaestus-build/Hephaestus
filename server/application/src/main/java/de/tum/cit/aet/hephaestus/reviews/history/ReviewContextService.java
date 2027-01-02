package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.PracticeLabels;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewContextDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRequestService;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
    private final ScmServerEndpointPolicy servers;

    /**
     * Refuses an address that is not an absolute HTTPS address with a host and no credentials. Only the simulator of the
     * {@code e2e} profile may have a plain HTTP address.
     */
    void requireAddress(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException(MALFORMED_ADDRESS, error);
        }
        boolean secure = "https".equalsIgnoreCase(uri.getScheme())
                || servers.isSimulationOrigin(uri.getScheme(), uri.getHost(), uri.getPort());
        if (!secure || uri.getHost() == null || uri.getUserInfo() != null)
            throw new IllegalArgumentException(MALFORMED_ADDRESS);
    }

    public ReviewContextDTO resolve(long workspaceId, String url, @Nullable String source) {
        return find(workspaceId, url, source).orElseThrow(() -> new EntityNotFoundException(NO_WORK_AT_ADDRESS));
    }

    /**
     * Empty when the workspace has no reviewed work at the address that this person may open; every failure to find that
     * out propagates. A tool that gives no answer now is such a failure, for each address of it.
     */
    public Optional<ReviewContextDTO> find(long workspaceId, String url) {
        return find(workspaceId, url, null);
    }

    private Optional<ReviewContextDTO> find(long workspaceId, String url, @Nullable String source) {
        requireAddress(url);
        return items.atUrl(workspaceId, url, source).flatMap(item -> {
            var context = context(workspaceId, item);
            if (context.isEmpty()) items.requireToolAnswers(workspaceId, url, source);
            return context;
        });
    }

    /** Empty also when no connection that reads the work lets this person open it. */
    private Optional<ReviewContextDTO> context(long workspaceId, ItemRef item) {
        var reference = references.items(workspaceId, List.of(item.itemId())).get(item.itemId());
        if (reference == null || !(reference.reference() instanceof ProviderReference.Visible)) return Optional.empty();
        var account = SecurityUtils.getCurrentAccountId().orElseThrow();
        boolean allowed = requests.mayRequest(workspaceId, items.pin(item, null), account);
        var refusal = allowed ? null : PracticeLabels.requestNotAllowed();
        return Optional.of(new ReviewContextDTO(
                Long.toString(workspaceId),
                workspaces.findById(workspaceId).orElseThrow().slug(),
                reference,
                allowed,
                // The review details are staff reads of personal records, which elevation does not open.
                access.isAdminWithoutElevation(),
                refusal == null ? null : refusal.text(),
                refusal));
    }
}

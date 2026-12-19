package de.tum.cit.aet.hephaestus.integration.scm.privacy;

import de.tum.cit.aet.hephaestus.connections.integration.core.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.core.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The person's pull request reviews. GitLab has no review object, so its sync derives a review's {@code native_id} from
 * the reviewer's GitLab user ID. Erasing the author therefore also replaces a GitLab review's ID with {@code -id}: sync
 * IDs are never negative, and the primary key is unique, so the new ID derives from no one and collides with nothing
 * (#6209). A GitHub review keeps the ID that GitHub issued.
 */
final class PullRequestReviewPersonDataStore extends JdbcPersonDataStore {
    private final IdentityProviderLookup providers;

    PullRequestReviewPersonDataStore(
            NamedParameterJdbcTemplate jdbc, ObjectMapper mapper, IdentityProviderLookup providers) {
        super(
                jdbc,
                mapper,
                "pull_request_review",
                "pull_request_review",
                "t.author_id = ANY(:users)",
                "id,commit_id,html_url,is_dismissed,state,submitted_at,author_id,pull_request_id,body,created_at,"
                        + "updated_at,author_can_push_to_repository,native_id,provider_id",
                "id",
                // The statement below assigns native_id only on a GitLab provider; this states the columns it erases.
                "author_id=NULL,body=NULL,native_id=-t.id",
                200);
        this.providers = providers;
    }

    @Override
    protected String eraseStatement(String where) {
        // Provider ids are numbers read now, so a provider registered after startup is covered.
        String gitLab = providers.findByType(IdentityProviderType.GITLAB).stream()
                .map(provider -> Long.toString(provider.id()))
                .collect(Collectors.joining(","));
        String derived = gitLab.isEmpty() ? "FALSE" : "t.provider_id IN (" + gitLab + ")";
        return "UPDATE \"pull_request_review\" t SET author_id=NULL,body=NULL,native_id=CASE WHEN " + derived
                + " THEN -t.id ELSE t.native_id END WHERE " + where;
    }
}

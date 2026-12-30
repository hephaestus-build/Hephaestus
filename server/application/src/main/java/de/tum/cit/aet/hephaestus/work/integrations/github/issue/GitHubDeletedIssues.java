package de.tum.cit.aet.hephaestus.work.integrations.github.issue;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItemKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.DeletedIssues;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueProof;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.ProvenDeletions;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.StoredIssue;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** Erases the issues that GitHub says were deleted. */
@Component
@RequiredArgsConstructor
public class GitHubDeletedIssues {
    private final GitHubCalls github;
    private final GitHubSyncProperties properties;
    private final DeletedIssues deletedIssues;
    private final SourceWrites writes;

    /**
     * @param grant of the connection that read the complete list
     * @param listed every number in the list
     */
    public ProvenDeletions erase(SourceGrant grant, Repository repository, Set<Integer> listed, BooleanSupplier stops) {
        var name =
                GitHubRepositoryNameParser.parse(repository.getNameWithOwner()).orElseThrow();
        var tool = new Answers(
                github.ofWorkspace(grant.workspaceId(), grant.connection()),
                properties.graphqlTimeout(),
                name,
                repository.getNativeId());
        var found = deletedIssues.findIssues(repository.getId(), listed, tool, stops);
        if (!found.issues().isEmpty())
            writes.write(grant, () -> {
                deletedIssues.erase(
                        grant.workspaceId(), repository, IdentityProviderType.GITHUB, DeletedItemKind.ISSUE, found);
                return true;
            });
        return found;
    }

    private record Answers(GitHubCalls.Access access, Duration longest, RepositoryOwnerAndName name, Long nativeId)
            implements IssueProof {
        @JsonIgnoreProperties(ignoreUnknown = true)
        private record Shown(
                @Nullable Long id,
                @JsonProperty("has_issues") @Nullable Boolean hasIssues) {}

        /** After a move GitHub answers with a redirect, and that has no id. */
        @Override
        public boolean showsRepository() {
            try {
                var shown = access.read(longest, Shown.class, "/repos/{owner}/{name}", name.owner(), name.name())
                        .getBody();
                return shown != null && Objects.equals(shown.id(), nativeId) && Boolean.TRUE.equals(shown.hasIssues());
            } catch (WebClientResponseException refusal) {
                return hidden(refusal);
            }
        }

        /**
         * GitHub answers 410 for a deleted issue if the access can read its repository. It answers 404 if the access cannot
         * read it, and 301 for an issue that has moved.
         */
        @Override
        public boolean isGone(StoredIssue issue) {
            try {
                access.read(
                        longest,
                        Void.class,
                        "/repos/{owner}/{name}/issues/{number}",
                        name.owner(),
                        name.name(),
                        issue.number());
                return false;
            } catch (WebClientResponseException.Gone deleted) {
                return true;
            } catch (WebClientResponseException refusal) {
                return hidden(refusal);
            }
        }

        @Override
        public void rethrowIfStopped(RuntimeException failure) {
            GitHubExceptionClassifier.rethrowIfStopped(failure);
        }

        /** A read that the tool refuses for the item says nothing. Every other failure is no answer. */
        private static boolean hidden(WebClientResponseException refusal) {
            return switch (replyOf(refusal)) {
                case ProviderReply.NotFound(), ProviderReply.Forbidden() -> false;
                default -> throw refusal;
            };
        }

        private static ProviderReply replyOf(WebClientResponseException refusal) {
            return ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now());
        }
    }
}

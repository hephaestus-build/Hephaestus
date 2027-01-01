package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.commit;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitErasure;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Links the commits of a GitLab repository to the users that GitLab names as their authors.
 * {@link GitLabCommitMergeRequestLinker} harvests the names while it reads merge requests.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
class GitLabCommitAuthors {

    private static final Logger log = LoggerFactory.getLogger(GitLabCommitAuthors.class);

    private final CommitRepository commitRepository;
    private final CommitContributorRepository commitContributorRepository;
    private final ProviderUserRepository userRepository;
    private final GitLabUserService userService;
    private final CommitErasure erasure;

    /** GitLab named an account beside each email. The email of an erased person leaves every commit of the provider. */
    void removeErased(Map<Long, Set<String>> authorEmails, long serverId) {
        authorEmails.forEach(
                (author, emails) -> emails.forEach(email -> erasure.removeIfErased(serverId, author, email)));
    }

    /** Asks GitLab for the authors that no row holds. An erased person is not asked for again (#6189). */
    Map<Long, GitLabUserLookup> readMissing(Long scopeId, Set<Long> authors, long serverId) {
        return userService.fetchCanonicalUsers(
                scopeId,
                authors.stream()
                        .filter(author -> !erasure.erased(serverId, author)
                                && userRepository
                                        .findByNativeIdAndServerId(author, serverId)
                                        .isEmpty())
                        .toList());
    }

    /**
     * Resolves each harvested {@code (author ID → email)} pair to a local {@code ProviderUser}
     * row and backfills {@code commit_contributor.user_id} and the denormalized
     * {@code git_commit.author_id} and {@code git_commit.committer_id} columns, all scoped to
     * this project, so that commit queries see the attributed user. An author without a row
     * gets one from {@code reported}, for example a former member of the group.
     */
    int attribute(
            Map<Long, Set<String>> authorEmails,
            Map<Long, GitLabUserLookup> reported,
            long serverId,
            Project project,
            String safeProjectPath) {
        if (authorEmails.isEmpty()) return 0;
        long repositoryId = project.getId();

        int contributorRowsUpdated = 0;
        int commitAuthorRowsUpdated = 0;
        int commitCommitterRowsUpdated = 0;
        int userEmailsBackfilled = 0;
        for (Map.Entry<Long, Set<String>> entry : authorEmails.entrySet()) {
            long author = entry.getKey();
            Set<String> emails = entry.getValue();
            if (emails == null || emails.isEmpty()) continue;
            // An erased person is linked to no commit again, and their row keeps no email (#6185, #6189).
            if (erasure.erased(serverId, author)) continue;

            Optional<ProviderUser> user = userRepository
                    .findByNativeIdAndServerId(author, serverId)
                    .or(() -> Optional.ofNullable(reported.get(author))
                            .map(lookup -> userService.findOrCreateUser(lookup, serverId)));
            Long userId = user.map(ProviderUser::getId).orElse(null);
            if (userId == null) continue;

            for (String email : emails) {
                contributorRowsUpdated +=
                        commitContributorRepository.backfillUserIdByEmail(email, repositoryId, userId);
                commitAuthorRowsUpdated += commitRepository.bulkUpdateAuthorIdByEmail(email, repositoryId, userId);
                commitCommitterRowsUpdated +=
                        commitRepository.bulkUpdateCommitterIdByEmail(email, repositoryId, userId);
            }

            // Enrich user.email when it is currently null, from emails GitLab itself resolved to
            // this account. We only set an email when a single candidate wins the best-email
            // selection so the column stays deterministic across sync runs.
            if (user.isPresent() && user.get().getEmail() == null) {
                String bestEmail = selectBestEmail(emails);
                if (bestEmail != null) {
                    if (userRepository
                            .backfillEmailIfNull(author, serverId, bestEmail)
                            .orElse(false)) {
                        userEmailsBackfilled++;
                    }
                }
            }
        }

        if (contributorRowsUpdated > 0
                || commitAuthorRowsUpdated > 0
                || commitCommitterRowsUpdated > 0
                || userEmailsBackfilled > 0) {
            log.info(
                    "Backfilled attribution via GitLab author resolution: projectPath={}, contributorRows={}, commitAuthorRows={}, commitCommitterRows={}, userEmailRows={}, authors={}",
                    safeProjectPath,
                    contributorRowsUpdated,
                    commitAuthorRowsUpdated,
                    commitCommitterRowsUpdated,
                    userEmailsBackfilled,
                    authorEmails.size());
        }

        return contributorRowsUpdated;
    }

    /**
     * Picks a stable, human-readable email from the harvested set. Autogenerated
     * GitLab/GitHub {@code *.noreply.*} addresses are deprioritised because they
     * defeat downstream identity matching; everything else is sorted alphabetically
     * so repeated sync runs pick the same winner.
     */
    @Nullable
    private static String selectBestEmail(Set<String> emails) {
        String fallback = null;
        String best = null;
        for (String email : emails) {
            if (email == null || email.isBlank()) continue;
            String normalized = email.trim().toLowerCase(Locale.ROOT);
            boolean isNoreply = normalized.contains(".noreply.") || normalized.endsWith("@noreply.gitlab.com");
            if (isNoreply) {
                if (fallback == null || normalized.compareTo(fallback) < 0) {
                    fallback = normalized;
                }
                continue;
            }
            if (best == null || normalized.compareTo(best) < 0) {
                best = normalized;
            }
        }
        return best != null ? best : fallback;
    }
}

package de.tum.cit.aet.hephaestus.work.scm.gitlab.commit;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitErasure;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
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
    private final UserRepository userRepository;
    private final GitLabUserService userService;
    private final CommitErasure erasure;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    /** GitLab named an account beside each email. The email of an erased person leaves every commit of the provider. */
    void removeErased(Map<Long, Set<String>> authorEmails, long providerId) {
        authorEmails.forEach(
                (author, emails) -> emails.forEach(email -> erasure.removeIfErased(providerId, author, email)));
    }

    /** Asks GitLab for the authors that no row holds. An erased person is not asked for again (#6189). */
    Map<Long, GitLabUserLookup> readMissing(Long scopeId, Set<Long> authors, long providerId) {
        return userService.fetchCanonicalUsers(
                scopeId,
                authors.stream()
                        .filter(author -> !erasure.erased(providerId, author)
                                && userRepository
                                        .findByNativeIdAndProviderId(author, providerId)
                                        .isEmpty())
                        .toList());
    }

    /**
     * Resolves each harvested {@code (author ID → email)} pair to a local {@code User}
     * row and backfills {@code commit_contributor.user_id} and the denormalized
     * {@code git_commit.author_id} and {@code git_commit.committer_id} columns, all scoped to
     * this repository, so that commit-centric queries (activity feeds) see the attributed user. An author without a row
     * gets one from {@code reported}, for example a former member of the group.
     */
    int attribute(
            Map<Long, Set<String>> authorEmails,
            Map<Long, GitLabUserLookup> reported,
            long providerId,
            Long scopeId,
            Repository repository,
            String safeProjectPath) {
        if (authorEmails.isEmpty()) return 0;
        long repositoryId = repository.getId();

        int contributorRowsUpdated = 0;
        int commitAuthorRowsUpdated = 0;
        int commitCommitterRowsUpdated = 0;
        int userEmailsBackfilled = 0;
        for (Map.Entry<Long, Set<String>> entry : authorEmails.entrySet()) {
            long author = entry.getKey();
            Set<String> emails = entry.getValue();
            if (emails == null || emails.isEmpty()) continue;
            // An erased person is linked to no commit again, and their row keeps no email (#6185, #6189).
            if (erasure.erased(providerId, author)) continue;

            Optional<User> user = userRepository
                    .findByNativeIdAndProviderId(author, providerId)
                    .or(() -> Optional.ofNullable(reported.get(author))
                            .map(lookup -> userService.findOrCreateUser(lookup, providerId)));
            Long userId = user.map(User::getId).orElse(null);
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
                            .backfillEmailIfNull(author, providerId, bestEmail)
                            .orElse(false)) {
                        userEmailsBackfilled++;
                    }
                }
            }
        }

        // ItemEventDefinition downstream consumers (the activity ledger) that commit author
        // identities
        // for this repository have been reconciled. The activity module listens for this
        // event and backfills COMMIT_CREATED rows whose actor_id was NULL at ingest time.
        if (commitAuthorRowsUpdated > 0) {
            eventPublisher.publishEvent(new ScmDomainEvent.CommitAuthorsReconciled(
                    repositoryId,
                    EventContext.forSync(
                            scopeId,
                            Objects.requireNonNull(RepositoryRef.from(repository)),
                            IdentityProviderType.GITLAB,
                            clock.instant())));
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

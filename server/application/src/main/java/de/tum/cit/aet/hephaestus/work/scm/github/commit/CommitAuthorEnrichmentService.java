package de.tum.cit.aet.hephaestus.work.scm.github.commit;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitErasure;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityResolutionRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityStop;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CredentialGeneration;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.util.CommitUtils;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator.GraphQlClassificationContext;
import de.tum.cit.aet.hephaestus.work.scm.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.user.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.graphql.ResponseError;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.stereotype.Service;

/**
 * Enriches commits with unresolved author/committer by querying the database
 * for stored email addresses and, if needed, the GitHub GraphQL API.
 * <p>
 * <b>Algorithm (email-based negative caching):</b>
 * <ol>
 *   <li>Query distinct unresolved author/committer emails from {@code git_commit}
 *       where {@code author_id IS NULL AND author_email IS NOT NULL}</li>
 *   <li>First pass: resolve each email against existing DB users via
 *       {@link CommitAuthorResolver#resolveByEmail} (direct match + noreply account id)</li>
 *   <li>Bulk update all commits sharing the resolved email in one statement</li>
 *   <li>For still-unresolved emails: pick one representative SHA per email,
 *       batch up to 50 per GraphQL query to get the login from GitHub</li>
 *   <li>Resolve login &rarr; user_id, then bulk update by email</li>
 * </ol>
 * <p>
 * <b>Negative caching:</b> Emails that cannot be resolved remain in the database
 * with {@code author_id IS NULL}. Each enrichment cycle re-attempts resolution
 * cheaply (two indexed DB lookups per email). When new users are synced to the
 * database, their emails will match on the next cycle — no TTL needed.
 * <p>
 * Emails are captured at commit ingestion (webhook or backfill) and stored on the
 * {@code git_commit} table, so enrichment never opens a repository clone.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class CommitAuthorEnrichmentService {

    /** Timeout for batch GraphQL queries (multiple commits per request). */
    private static final Duration GRAPHQL_TIMEOUT = Duration.ofSeconds(60);

    /**
     * Maximum number of commit SHAs to batch in a single GraphQL query.
     * Each SHA becomes an aliased field; cost is ~1 point regardless of alias count.
     */
    private static final int BATCH_SIZE = 50;

    /** Maximum retry attempts for GraphQL error classification. */
    private static final int MAX_RETRY_ATTEMPTS = 3;

    /** Pattern to validate SHA-1 hex strings (prevents injection into dynamic query). */
    private static final Pattern SHA_PATTERN = Pattern.compile("^[0-9a-f]{40}$");

    private static final Pattern COMMIT_ALIAS = Pattern.compile("commit\\d+");

    /**
     * Emails that should never be resolved to a user. GitHub's web-flow bot uses
     * {@code noreply@github.com} as the committer email for squash merges done via
     * the web UI. This always resolves to {@code user: null} in GraphQL, wasting API
     * calls. Filtering these out avoids unnecessary resolution attempts.
     */
    private static final Set<String> UNRESOLVABLE_EMAILS = Set.of("noreply@github.com");

    /** Co-authors from Co-authored-by trailers. GitHub returns at most this many. */
    private static final String ALL_AUTHORS_FIELD =
            "        authors(first: 100) { nodes { email user { login databaseId name email avatarUrl url createdAt updatedAt } } }\n";

    /** Type reference for deserializing GraphQL fields as {@code Map<String, Object>} without unchecked casts. */
    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE_REF =
            new ParameterizedTypeReference<>() {};

    private final CommitRepository commitRepository;
    private final CommitContributorRepository contributorRepository;
    private final CommitIdentityResolutionRepository identityResolutions;
    private final CommitAuthorResolver authorResolver;
    private final CommitErasure erasure;
    private final GitHubGraphQlClientProvider graphQlClientProvider;
    private final GitHubGraphQlSyncCoordinator graphQlSyncCoordinator;
    private final GitHubExceptionClassifier exceptionClassifier;
    private final GitHubUserProcessor userProcessor;
    private final SourceWrites sourceWrites;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    /**
     * Enriches unresolved commit authors/committers for a repository.
     * <p>
     * This method is safe to call repeatedly &mdash; it only processes commits where
     * {@code author_id} or {@code committer_id} is NULL and the corresponding email is stored.
     *
     * @param repositoryId     the repository database ID
     * @param nameWithOwner    the repository name with owner (e.g. "owner/repo")
     * @param scopeId          the scope ID for GraphQL client authentication
     * @param providerId       the provider ID for scoping user lookups
     * @param repository       the repository entity used to populate the {@link RepositoryRef}
     *                         on the published {@link ScmDomainEvent.CommitAuthorsReconciled} event;
     *                         may be {@code null} when a reference cannot be materialised.
     * @return the number of commits enriched
     */
    public int enrichCommitAuthors(
            Long repositoryId,
            String nameWithOwner,
            @Nullable Long scopeId,
            Long providerId,
            @Nullable Repository repository) {
        int coAuthors = scopeId == null ? 0 : enrichCoAuthors(repositoryId, nameWithOwner, scopeId, providerId);

        // Phase 1: Find all distinct unresolved emails from the database
        List<String> unresolvedAuthorEmails =
                commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(repositoryId);
        List<String> unresolvedCommitterEmails =
                commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(repositoryId);

        // A noreply address can name an erased person without GitHub's answer. Their email leaves every commit.
        Set<String> erasedEmails = Stream.concat(unresolvedAuthorEmails.stream(), unresolvedCommitterEmails.stream())
                .distinct()
                .filter(email -> erasure.removeIfErasedNoreply(providerId, email))
                .collect(Collectors.toSet());

        // Filter out known-unresolvable emails (e.g., GitHub web-flow bot)
        unresolvedAuthorEmails = unresolvedAuthorEmails.stream()
                .filter(e -> !UNRESOLVABLE_EMAILS.contains(e) && !erasedEmails.contains(e))
                .toList();
        unresolvedCommitterEmails = unresolvedCommitterEmails.stream()
                .filter(e -> !UNRESOLVABLE_EMAILS.contains(e) && !erasedEmails.contains(e))
                .toList();

        if (unresolvedAuthorEmails.isEmpty() && unresolvedCommitterEmails.isEmpty()) {
            log.debug("No unresolved commit authors: repoId={}", repositoryId);
            return coAuthors;
        }

        log.debug(
                "Found unresolved emails: repoId={}, authorEmails={}, committerEmails={}",
                repositoryId,
                unresolvedAuthorEmails.size(),
                unresolvedCommitterEmails.size());

        // Phase 2: First pass — try resolving by email using existing DB users. GitHub said that no account owns
        // some emails: a stored email must not link them again, so only GitHub's own answer in phase 4 can.
        Set<@Nullable String> noAccount = new HashSet<>(identityResolutions.findNoAccountEmails(repositoryId));
        int enrichedByEmail = enrichByEmail(
                repositoryId,
                unresolvedAuthorEmails.stream()
                        .filter(e -> !noAccount.contains(e))
                        .toList(),
                unresolvedCommitterEmails.stream()
                        .filter(e -> !noAccount.contains(e))
                        .toList(),
                providerId);

        // Phase 3: Re-check which emails are still unresolved after email pass
        List<String> stillUnresolvedAuthorEmails =
                commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(repositoryId);
        List<String> stillUnresolvedCommitterEmails =
                commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(repositoryId);

        Set<String> allStillUnresolved = new HashSet<>(stillUnresolvedAuthorEmails);
        allStillUnresolved.addAll(stillUnresolvedCommitterEmails);

        int enrichedByApi = 0;
        if (allStillUnresolved.isEmpty()) {
            log.info("Enriched all commit authors via email: repoId={}, enriched={}", repositoryId, enrichedByEmail);
        } else if (scopeId == null) {
            log.debug(
                    "Skipping GitHub API enrichment: reason=noScopeId, repoId={}, remaining={}",
                    repositoryId,
                    allStillUnresolved.size());
        } else {
            // Phase 4: Cluster remaining unresolved by email, fetch from GitHub GraphQL API
            enrichedByApi = enrichByGitHubGraphQl(
                    repositoryId,
                    nameWithOwner,
                    scopeId,
                    stillUnresolvedAuthorEmails,
                    stillUnresolvedCommitterEmails,
                    providerId);
        }

        int total = enrichedByEmail + enrichedByApi;

        // ItemEventDefinition downstream consumers (the activity ledger) that commit author
        // identities
        // for this repository have been reconciled. The activity module listens for this
        // event and backfills COMMIT_CREATED rows whose actor_id was NULL at ingest time.
        // Must publish regardless of which phase did the work — a Phase-2-only enrichment
        // would otherwise silently fail to trigger the activity backfill.
        if (total > 0 && scopeId != null && repository != null) {
            var reconciled = new ScmDomainEvent.CommitAuthorsReconciled(
                    repositoryId,
                    EventContext.forSync(
                            scopeId,
                            Objects.requireNonNull(RepositoryRef.from(repository)),
                            IdentityProviderType.GITHUB,
                            clock.instant()));
            sourceWrites.writeLocal(() -> {
                eventPublisher.publishEvent(reconciled);
                return null;
            });
        }

        log.info(
                "Completed commit author enrichment: repoId={}, enrichedByEmail={}, enrichedByApi={}, total={}",
                repositoryId,
                enrichedByEmail,
                enrichedByApi,
                total);
        return total + coAuthors;
    }

    /**
     * Asks GitHub again for each co-author address that no user is linked to. The metadata enrichment asks once for each
     * commit, so a person who adds the address to their account later is linked here. A review waits for that link.
     */
    private int enrichCoAuthors(Long repositoryId, String nameWithOwner, long scopeId, Long providerId) {
        // A noreply address can name an erased person without GitHub's answer. Their email leaves every commit.
        var unlinked = contributorRepository.findUnlinkedCoAuthors(repositoryId).stream()
                .filter(coAuthor -> !erasure.removeIfErasedNoreply(providerId, coAuthor.email()))
                .toList();
        List<String> shas = unlinked.stream()
                .map(CommitContributorRepository.UnlinkedCoAuthor::sha)
                .distinct()
                .toList();
        if (shas.isEmpty()) return 0;
        SourceGrant grant = sourceWrites.begin(scopeId, IntegrationKind.GITHUB);
        Map<String, String> emailToLogin = fetchCommitAuthorsBatched(
                grant, nameWithOwner, scopeId, shas, ALL_AUTHORS_FIELD, this::extractCoAuthorLogins, providerId);
        int linked = 0;
        for (var coAuthor : unlinked) {
            Long userId = authorResolver.resolveByLogin(emailToLogin.get(coAuthor.email()), providerId);
            if (userId != null)
                linked += sourceWrites.write(
                        grant,
                        () -> contributorRepository.backfillUserIdByEmail(coAuthor.email(), repositoryId, userId));
        }
        log.info(
                "Asked GitHub again for co-authors: repoId={}, addresses={}, linkedRows={}",
                repositoryId,
                unlinked.size(),
                linked);
        return linked;
    }

    private void extractCoAuthorLogins(
            ClientGraphQlResponse response,
            List<String> batch,
            Map<String, String> emailToLogin,
            Map<String, @Nullable Long> emailToAccount,
            Map<Long, GitHubUserDTO> usersToUpsert) {
        for (int i = 0; i < batch.size(); i++) {
            if (!(response.field("repository.commit" + i).getValue() instanceof Map<?, ?> commit)
                    || !(commit.get("authors") instanceof Map<?, ?> authors)
                    || !(authors.get("nodes") instanceof List<?> nodes)) continue;
            for (Object node : nodes) {
                if (!(node instanceof Map<?, ?> actor) || !(actor.get("email") instanceof String email)) continue;
                if (namesNoAccount(response, i, actor)) emailToAccount.putIfAbsent(email, null);
                UserSnapshot snapshot = snapshotOf(node);
                if (snapshot == null) continue;
                emailToLogin.putIfAbsent(email, snapshot.login());
                if (snapshot.user() != null) {
                    usersToUpsert.putIfAbsent(snapshot.user().getDatabaseId(), snapshot.user());
                    emailToAccount.putIfAbsent(email, snapshot.user().getDatabaseId());
                }
            }
        }
    }

    /**
     * First pass: resolve authors by email using {@link CommitAuthorResolver#resolveByEmail}.
     * This resolves noreply emails that hold an account id and direct email matches without any API call.
     * Uses bulk update by email — one UPDATE per distinct email.
     */
    private int enrichByEmail(
            Long repositoryId,
            List<String> unresolvedAuthorEmails,
            List<String> unresolvedCommitterEmails,
            Long providerId) {
        int enriched = 0;

        for (String email : unresolvedAuthorEmails) {
            Long userId = authorResolver.resolveByEmail(email, providerId, IdentityProviderType.GITHUB);
            if (userId != null) {
                int updated = sourceWrites.writeLocal(
                        () -> commitRepository.bulkUpdateAuthorIdFromStoredEmail(email, repositoryId, userId));
                enriched += updated;
                log.debug("Enriched {} commits author by email: userId={}, repoId={}", updated, userId, repositoryId);
            }
        }

        for (String email : unresolvedCommitterEmails) {
            Long userId = authorResolver.resolveByEmail(email, providerId, IdentityProviderType.GITHUB);
            if (userId != null) {
                int updated = sourceWrites.writeLocal(
                        () -> commitRepository.bulkUpdateCommitterIdFromStoredEmail(email, repositoryId, userId));
                enriched += updated;
                log.debug(
                        "Enriched {} commits committer by email: userId={}, repoId={}", updated, userId, repositoryId);
            }
        }

        return enriched;
    }

    /**
     * Second pass: for each still-unresolved email, find ONE representative commit SHA,
     * fetch from GitHub GraphQL API (batched up to 50 per query) to get the login,
     * then bulk update all commits sharing that email.
     */
    private int enrichByGitHubGraphQl(
            Long repositoryId,
            String nameWithOwner,
            Long scopeId,
            List<String> unresolvedAuthorEmails,
            List<String> unresolvedCommitterEmails,
            Long providerId) {
        // Collect all unique unresolved emails
        Set<String> allUnresolvedEmails = new HashSet<>(unresolvedAuthorEmails);
        allUnresolvedEmails.addAll(unresolvedCommitterEmails);

        if (allUnresolvedEmails.isEmpty()) {
            return 0;
        }

        // Single query: get one representative SHA per unresolved email
        Map<String, String> emailToRepSha = new HashMap<>();
        for (Object[] row : commitRepository.findRepresentativeShasByUnresolvedEmail(repositoryId)) {
            String email = (String) row[0];
            String sha = (String) row[1];
            // Only keep emails that are still in our unresolved set, deduplicate
            if (allUnresolvedEmails.contains(email)) {
                emailToRepSha.putIfAbsent(email, sha);
            }
        }

        if (emailToRepSha.isEmpty()) {
            return 0;
        }

        // Build reverse map: SHA → emails (for GraphQL response extraction). One commit can represent two people.
        Map<String, List<String>> shaToEmails = new HashMap<>();
        for (var entry : emailToRepSha.entrySet()) {
            String sha = entry.getValue();
            if (SHA_PATTERN.matcher(sha).matches()) {
                shaToEmails.computeIfAbsent(sha, asked -> new ArrayList<>()).add(entry.getKey());
            }
        }

        if (shaToEmails.isEmpty()) {
            return 0;
        }

        List<String> validShas = new ArrayList<>(shaToEmails.keySet());

        log.debug(
                "Fetching {} representative commits via GraphQL: repoId={}, repo={}",
                validShas.size(),
                repositoryId,
                nameWithOwner);

        // Fetch commit authors in batches via GraphQL
        SourceGrant grant = sourceWrites.begin(scopeId, IntegrationKind.GITHUB);
        Map<String, String> emailToLogin = fetchCommitAuthorsBatched(
                grant,
                nameWithOwner,
                scopeId,
                validShas,
                "",
                (response, batch, logins, accounts, users) ->
                        extractLoginsFromResponse(response, batch, shaToEmails, logins, accounts, users),
                providerId);

        // Bulk update: for each email → login, resolve login → user_id,
        // then update all commits with that email
        int enriched = 0;

        // Author updates
        for (String email : unresolvedAuthorEmails) {
            String login = emailToLogin.get(email);
            if (login == null) {
                continue;
            }
            Long userId = authorResolver.resolveByLogin(login, providerId);
            if (userId != null) {
                int updated = sourceWrites.write(
                        grant, () -> commitRepository.bulkUpdateAuthorIdByEmail(email, repositoryId, userId));
                enriched += updated;
                log.debug(
                        "Enriched {} commits author via GraphQL: userId={}, repoId={}", updated, userId, repositoryId);
            }
        }

        // Committer updates
        for (String email : unresolvedCommitterEmails) {
            String login = emailToLogin.get(email);
            if (login == null) {
                continue;
            }
            Long userId = authorResolver.resolveByLogin(login, providerId);
            if (userId != null) {
                int updated = sourceWrites.write(
                        grant, () -> commitRepository.bulkUpdateCommitterIdByEmail(email, repositoryId, userId));
                enriched += updated;
                log.debug(
                        "Enriched {} commits committer via GraphQL: userId={}, repoId={}",
                        updated,
                        userId,
                        repositoryId);
            }
        }

        return enriched;
    }

    /**
     * Fetches commit author/committer logins via GitHub GraphQL API using
     * alias-based batching. Batches up to {@link #BATCH_SIZE} SHAs per query.
     * <p>
     * Each query uses dynamic aliases to fetch multiple commits in a single
     * GraphQL request:
     * <pre>{@code
     * query {
     *   rateLimit { cost limit remaining resetAt }
     *   repository(owner: "owner", name: "repo") {
     *     commit0: object(oid: "sha1") { ... on Commit { author { email user { login } } committer { email user { login } } } }
     *     commit1: object(oid: "sha2") { ... }
     *   }
     * }
     * }</pre>
     *
     * @param extraCommitField a field of each commit to read besides its author and its committer, or ""
     * @param reader adds the logins, the accounts and the users of one answered batch
     * @return map from email to GitHub login
     */
    private Map<String, String> fetchCommitAuthorsBatched(
            SourceGrant grant,
            String nameWithOwner,
            Long scopeId,
            List<String> shas,
            String extraCommitField,
            LoginReader reader,
            Long providerId) {
        Map<String, String> emailToLogin = new HashMap<>();
        // Null when GitHub answered that no account owns the email.
        Map<String, @Nullable Long> emailToAccount = new HashMap<>();
        Map<Long, GitHubUserDTO> usersToUpsert = new HashMap<>();
        String[] parts = nameWithOwner.split("/", 2);
        if (parts.length != 2) {
            log.warn("Invalid nameWithOwner format: {}", nameWithOwner);
            return emailToLogin;
        }
        String owner = parts[0];
        String repoName = parts[1];

        // Process in batches
        for (int batchStart = 0; batchStart < shas.size(); batchStart += BATCH_SIZE) {
            int batchEnd = Math.min(batchStart + BATCH_SIZE, shas.size());
            List<String> batch = shas.subList(batchStart, batchEnd);

            // Check rate limit before each batch
            if (graphQlClientProvider.isRateLimitCritical(scopeId)) {
                if (!graphQlSyncCoordinator.waitForRateLimitIfNeeded(
                        scopeId, "commit author enrichment", "repo", nameWithOwner, log)) {
                    log.warn(
                            "Aborting commit author enrichment due to rate limit: repo={}, processed={}/{}",
                            nameWithOwner,
                            batchStart,
                            shas.size());
                    break;
                }
            }

            fetchBatch(
                    buildBatchQuery(owner, repoName, batch, extraCommitField),
                    scopeId,
                    nameWithOwner,
                    response -> reader.read(response, batch, emailToLogin, emailToAccount, usersToUpsert));
        }

        emailToAccount.forEach((email, account) -> {
            if (erasure.removeIfErased(providerId, account, email)) emailToLogin.remove(email);
        });

        upsertUsers(grant, usersToUpsert, nameWithOwner, providerId);

        return emailToLogin;
    }

    /**
     * Reads a single batch of commit SHAs. An answer with a passing error, and a short limit, get another attempt.
     */
    private void fetchBatch(
            String queryString, Long scopeId, String nameWithOwner, Consumer<ClientGraphQlResponse> onResponse) {
        int retryAttempt = 0;
        while (retryAttempt <= MAX_RETRY_ATTEMPTS) {
            try {
                var client = graphQlClientProvider.forScope(scopeId, GRAPHQL_TIMEOUT);
                ClientGraphQlResponse response =
                        client.document(queryString).execute().block();

                // Classify GraphQL errors
                if (response == null || !response.isValid()) {
                    ClassificationResult classification = graphQlSyncCoordinator.classifyGraphQlErrors(response);
                    if (classification != null) {
                        if (graphQlSyncCoordinator.handleGraphQlClassification(new GraphQlClassificationContext(
                                classification,
                                retryAttempt,
                                MAX_RETRY_ATTEMPTS,
                                "commit author enrichment",
                                "repo",
                                nameWithOwner,
                                log))) {
                            retryAttempt++;
                            continue;
                        }
                        // Non-retryable — abort this batch
                        log.warn(
                                "Aborting commit enrichment batch: repo={}, error={}",
                                nameWithOwner,
                                classification.message());
                        break;
                    }
                    log.warn(
                            "Invalid GraphQL response for commit enrichment: repo={}, errors={}",
                            nameWithOwner,
                            response != null ? response.getErrors() : "null");
                    break;
                }

                // Extract results from aliased fields
                onResponse.accept(response);
                break; // Success — exit retry loop
            } catch (Exception e) {
                ClassificationResult classification = exceptionClassifier.classifyWithDetails(e);
                if (graphQlSyncCoordinator.handleGraphQlClassification(new GraphQlClassificationContext(
                        classification,
                        retryAttempt,
                        MAX_RETRY_ATTEMPTS,
                        "commit author enrichment",
                        "repo",
                        nameWithOwner,
                        log))) {
                    retryAttempt++;
                    continue;
                }
                // Non-retryable — abort this batch
                break;
            }
        }
    }

    /**
     * Reads every actor of the given commits, for callers that need GitHub's answer for an email. Each batch is one read
     * that {@link ProviderReply} classifies, so a throttle is never a miss, whatever form GitHub gives it.
     *
     * @return the actors per SHA, and what stopped the read before GitHub had its say about each commit; a SHA has no entry
     *     when GitHub gave no answer for that commit
     */
    public CommitActors fetchCommitActors(
            String nameWithOwner, long scopeId, ConnectionFencingToken connection, List<String> shas) {
        Map<String, List<CommitActor>> actors = new HashMap<>();
        String[] parts = nameWithOwner.split("/", 2);
        if (parts.length != 2) {
            return new CommitActors(actors, null);
        }
        List<String> valid =
                shas.stream().filter(sha -> SHA_PATTERN.matcher(sha).matches()).toList();
        var credential = CredentialGeneration.of(connection);
        for (int start = 0; start < valid.size(); start += BATCH_SIZE) {
            List<String> batch = valid.subList(start, Math.min(start + BATCH_SIZE, valid.size()));
            ProviderReply reply;
            CommitIdentityStop stop;
            try {
                reply = readActors(
                        buildBatchQuery(parts[0], parts[1], batch, ALL_AUTHORS_FIELD),
                        scopeId,
                        connection,
                        batch,
                        actors);
                stop = CommitIdentityStop.after(reply, credential);
            } catch (RuntimeException failure) {
                reply = new ProviderReply.Failed(failure.getClass().getSimpleName());
                stop = ProviderReply.causeOf(failure, InstallationRefusedException.class) != null
                                || ProviderReply.causeOf(failure, InstallationNotFoundException.class) != null
                        ? CommitIdentityStop.credentialLost()
                        : CommitIdentityStop.after(failure, credential);
            }
            if (!(reply instanceof ProviderReply.Ok)) {
                log.warn(
                        "Stopped a commit actor read on the provider's reply: repo={}, reply={}, stop={}",
                        nameWithOwner,
                        reply.getClass().getSimpleName(),
                        stop == null ? null : stop.getClass().getSimpleName());
                return new CommitActors(actors, stop);
            }
        }
        return new CommitActors(actors, null);
    }

    /** One read of a batch, classified once. Answers of an {@code Ok} or a throttled reply go into {@code actors}. */
    private ProviderReply readActors(
            String queryString,
            long scopeId,
            ConnectionFencingToken connection,
            List<String> batch,
            Map<String, List<CommitActor>> actors) {
        var seen = new AtomicReference<ProviderReply.@Nullable Exchange>();
        var client = graphQlClientProvider.forConnection(scopeId, connection, GRAPHQL_TIMEOUT, seen::set);
        var response = client.document(queryString).execute().block();
        if (response == null) {
            return new ProviderReply.Failed(ProviderReply.FailureKind.SERVER, "no response");
        }
        var reply = ProviderReply.classify(
                ProviderReply.graphQlSignal(response, seen.get(), error -> commitAlias(error) != null), Instant.now());
        if (reply instanceof ProviderReply.Ok || reply instanceof ProviderReply.Throttled) {
            if (response.isValid()) extractActors(response, batch, actors, reply instanceof ProviderReply.Throttled);
        }
        return reply;
    }

    /**
     * The actors that GitHub gave per SHA, and what stopped the read. With a stop, a question without an answer is no miss.
     */
    public record CommitActors(
            Map<String, List<CommitActor>> bySha, @Nullable CommitIdentityStop stop) {}

    /**
     * The actors of each commit of an answered batch. An error under one commit's alias spoils only that commit, for
     * example a SHA that GitHub no longer has. Under a throttle, which can cut a resolution short, only a named account
     * is an answer: a null user then says nothing.
     */
    private void extractActors(
            ClientGraphQlResponse response,
            List<String> batch,
            Map<String, List<CommitActor>> actors,
            boolean cutShort) {
        Set<String> spoiled = new HashSet<>();
        for (ResponseError error : response.getErrors()) {
            String alias = commitAlias(error);
            if (alias != null) spoiled.add(alias);
        }
        if (!spoiled.isEmpty()) {
            log.warn(
                    "Left commits without an actor answer on their GraphQL errors: commits={}, unanswered={}",
                    batch.size(),
                    spoiled.size());
        }
        for (int i = 0; i < batch.size(); i++) {
            if (spoiled.contains("commit" + i)) continue;
            // The value as GitHub sent it. The mapper of the client leaves out each null, and a null user is an answer.
            if (!(response.field("repository.commit" + i).getValue() instanceof Map<?, ?> commitData)) continue;
            List<Object> found = new ArrayList<>();
            found.add(commitData.get("author"));
            found.add(commitData.get("committer"));
            if (commitData.get("authors") instanceof Map<?, ?> authors
                    && authors.get("nodes") instanceof List<?> nodes) {
                found.addAll(nodes);
            }
            actors.put(
                    batch.get(i),
                    found.stream()
                            .<CommitActor>mapMulti((actor, sink) -> {
                                if (actor instanceof Map<?, ?> map && map.get("email") instanceof String email) {
                                    sink.accept(actorOf(email, map, cutShort));
                                }
                            })
                            .toList());
        }
    }

    /** The commit alias that an error's path names, {@code repository.commitN...}; null for an error of no commit. */
    private static @Nullable String commitAlias(ResponseError error) {
        List<Object> path = error.getParsedPath();
        if (path.size() < 2 || !"repository".equals(path.get(0))) return null;
        return path.get(1) instanceof String alias
                        && COMMIT_ALIAS.matcher(alias).matches()
                ? alias
                : null;
    }

    /**
     * Only an explicit {@code user: null} says that no account owns the email, and not under a throttle, which can cut
     * the resolution short. Anything unreadable is no answer.
     */
    private CommitActor actorOf(String email, Map<?, ?> actor, boolean cutShort) {
        if (actor.containsKey("user") && actor.get("user") == null) {
            return new CommitActor(email, null, !cutShort);
        }
        UserSnapshot snapshot = snapshotOf(actor);
        GitHubUserDTO user = snapshot == null ? null : snapshot.user();
        return new CommitActor(email, user, user != null);
    }

    /**
     * Builds a dynamic GraphQL query with alias-based batching for commit lookups.
     * <p>
     * SHAs are baked directly into the query string because GraphQL aliases are
     * syntactic (cannot use variables for alias names). SHA validation is performed
     * before calling this method to prevent injection.
     */
    private String buildBatchQuery(String owner, String repoName, List<String> shas, String extraCommitField) {
        StringBuilder sb = new StringBuilder();
        sb.append("query {\n");
        sb.append("  rateLimit { cost limit remaining resetAt }\n");
        sb.append("  repository(owner: \"")
                .append(owner)
                .append("\", name: \"")
                .append(repoName)
                .append("\") {\n");

        for (int i = 0; i < shas.size(); i++) {
            sb.append("    commit")
                    .append(i)
                    .append(": object(oid: \"")
                    .append(shas.get(i))
                    .append("\") {\n");
            sb.append("      ... on Commit {\n");
            sb.append("        oid\n");
            sb.append(
                    "        author { email user { login databaseId name email avatarUrl url createdAt updatedAt } }\n");
            sb.append(
                    "        committer { email user { login databaseId name email avatarUrl url createdAt updatedAt } }\n");
            sb.append(extraCommitField);
            sb.append("      }\n");
            sb.append("    }\n");
        }

        sb.append("  }\n");
        sb.append("}\n");
        return sb.toString();
    }

    /**
     * Extracts author/committer logins from a batched GraphQL response.
     * <p>
     * Each aliased field ({@code commit0}, {@code commit1}, ...) maps to a commit
     * object with optional {@code author.user.login} and {@code committer.user.login}.
     * The {@code user} field is nullable — null when GitHub can't match the commit
     * email to a GitHub account. A login maps only to the email of its own actor.
     */
    private void extractLoginsFromResponse(
            ClientGraphQlResponse response,
            List<String> batch,
            Map<String, List<String>> shaToEmails,
            Map<String, String> emailToLogin,
            Map<String, @Nullable Long> emailToAccount,
            Map<Long, GitHubUserDTO> usersToUpsert) {
        for (int i = 0; i < batch.size(); i++) {
            String sha = batch.get(i);
            String fieldPath = "repository.commit" + i;

            try {
                ClientResponseField field = response.field(fieldPath);
                if (field.getValue() == null) {
                    log.debug("Commit not found on GitHub: sha={}", sha);
                    continue;
                }

                Map<String, Object> commitData = field.toEntity(MAP_TYPE_REF);
                if (commitData == null) {
                    continue;
                }

                // The commit represents these emails only. Another actor of it is someone else.
                for (String email : shaToEmails.getOrDefault(sha, List.of()))
                    extractLogin(response, i, commitData, email, emailToLogin, emailToAccount, usersToUpsert);
            } catch (Exception e) {
                log.debug(
                        "Failed to extract login for commit: sha={}, error={}",
                        sha,
                        e.getClass().getSimpleName());
            }
        }
    }

    private void extractLogin(
            ClientGraphQlResponse response,
            int commit,
            Map<String, Object> commitData,
            String email,
            Map<String, String> emailToLogin,
            Map<String, @Nullable Long> emailToAccount,
            Map<Long, GitHubUserDTO> usersToUpsert) {
        for (String role : List.of("author", "committer")) {
            if (!actorHasEmail(commitData, role, email)) {
                continue;
            }
            UserSnapshot snapshot = extractUserSnapshot(commitData, role);
            if (snapshot != null) {
                emailToLogin.putIfAbsent(email, snapshot.login());
                if (snapshot.user() != null) {
                    usersToUpsert.putIfAbsent(snapshot.user().getDatabaseId(), snapshot.user());
                    emailToAccount.putIfAbsent(email, snapshot.user().getDatabaseId());
                }
                return;
            }
            // The value as GitHub sent it. The mapper of the client leaves out each null.
            if (response.field("repository.commit" + commit).getValue() instanceof Map<?, ?> sent
                    && sent.get(role) instanceof Map<?, ?> actor
                    && namesNoAccount(response, commit, actor)) emailToAccount.putIfAbsent(email, null);
        }
    }

    /**
     * Whether GitHub says that no account owns the email of an actor of this commit of the batch. Without a whole answer
     * a null user says nothing. The next run then asks again.
     */
    private static boolean namesNoAccount(ClientGraphQlResponse response, int commit, Map<?, ?> actor) {
        return actor.containsKey("user") && actor.get("user") == null && isWhole(response, commit);
    }

    /**
     * Whether GitHub answered about this commit of the batch in full. An error under the alias of another commit says
     * nothing about it. An error without an alias can be about each commit, and a throttle can cut each of them short.
     */
    static boolean isWhole(ClientGraphQlResponse response, int commit) {
        if (response.getErrors().isEmpty()) return true;
        var reply = ProviderReply.classify(
                ProviderReply.graphQlSignal(response, null, error -> commitAlias(error) != null), Instant.now());
        return reply instanceof ProviderReply.Ok
                && response.getErrors().stream().noneMatch(error -> ("commit" + commit).equals(commitAlias(error)));
    }

    private static boolean actorHasEmail(Map<String, Object> commitData, String role, String email) {
        return commitData.get(role) instanceof Map<?, ?> actor
                && actor.get("email") instanceof String actorEmail
                && email.equalsIgnoreCase(actorEmail);
    }

    /**
     * Extracts user info from a nested path like {@code author.user} or
     * {@code committer.user} in the GraphQL commit data.
     *
     * @param commitData the deserialized commit map from GraphQL
     * @param role       "author" or "committer"
     * @return the user snapshot, or null if not present
     */
    @Nullable
    private UserSnapshot extractUserSnapshot(Map<String, Object> commitData, String role) {
        return snapshotOf(commitData.get(role));
    }

    @Nullable
    private UserSnapshot snapshotOf(@Nullable Object actor) {
        try {
            if (!(actor instanceof Map<?, ?> roleMap)) {
                return null;
            }
            Object userObj = roleMap.get("user");
            if (!(userObj instanceof Map<?, ?> userMap)) {
                return null;
            }
            String login = normalizeString(userMap.get("login"));
            if (login == null) {
                return null;
            }

            Long databaseId = toLong(userMap.get("databaseId"));
            GitHubUserDTO user = null;
            if (databaseId != null) {
                user = new GitHubUserDTO(
                        null,
                        databaseId,
                        login,
                        normalizeString(userMap.get("avatarUrl")),
                        normalizeString(userMap.get("url")),
                        normalizeString(userMap.get("name")),
                        normalizeString(userMap.get("email")),
                        inferUserType(login));
            }

            return new UserSnapshot(login, user);
        } catch (Exception e) {
            log.debug("Failed to extract actor login: error={}", e.getClass().getSimpleName());
            return null;
        }
    }

    private void upsertUsers(
            SourceGrant grant, Map<Long, GitHubUserDTO> usersToUpsert, String nameWithOwner, Long providerId) {
        if (usersToUpsert.isEmpty()) {
            return;
        }
        int processed = 0;
        for (GitHubUserDTO dto : usersToUpsert.values()) {
            if (dto == null || dto.getDatabaseId() == null || dto.login() == null) {
                continue;
            }
            try {
                sourceWrites.writeWithRetry(grant, () -> userProcessor.ensureExists(dto, providerId));
                processed++;
            } catch (ConnectionEndedException | SyncRunLostException e) {
                throw e;
            } catch (Exception e) {
                log.debug(
                        "Failed to upsert user from commit enrichment: repo={}, userNativeId={}, error={}",
                        nameWithOwner,
                        dto.getDatabaseId(),
                        e.getClass().getSimpleName());
            }
        }
        log.debug("Upserted {} users from commit enrichment: repo={}", processed, nameWithOwner);
    }

    private static @Nullable String normalizeString(@Nullable Object value) {
        return CommitUtils.normalizeString(value);
    }

    private static @Nullable Long toLong(@Nullable Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String s) {
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static User.Type inferUserType(String login) {
        if (login != null && login.toLowerCase(Locale.ROOT).endsWith("[bot]")) {
            return User.Type.BOT;
        }
        return User.Type.USER;
    }

    private interface LoginReader {
        void read(
                ClientGraphQlResponse response,
                List<String> batch,
                Map<String, String> emailToLogin,
                Map<String, @Nullable Long> emailToAccount,
                Map<Long, GitHubUserDTO> usersToUpsert);
    }

    private record UserSnapshot(String login, @Nullable GitHubUserDTO user) {}

    /**
     * One actor of a commit.
     *
     * @param user the account, or null
     * @param answered false when the response could not be read: a null {@code user} then says nothing
     */
    public record CommitActor(String email, @Nullable GitHubUserDTO user, boolean answered) {}
}

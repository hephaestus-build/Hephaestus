package de.tum.cit.aet.hephaestus.work.scm.github.commit;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributor;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.ErasedCommitActors;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.util.CommitUtils;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator.GraphQlClassificationContext;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GraphQlConnectionOverflowDetector;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.GitHubGraphQlFragments;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.stereotype.Service;

/**
 * Enriches commits with multi-author contributor data and associated pull request links.
 * <p>
 * <b>Contributors (R1):</b> Fetches all authors from GitHub's {@code Commit.authors(first:10)}
 * GraphQL field, which automatically parses Co-authored-by trailers from squash merge commit
 * messages. Stores each author as a {@link CommitContributor} row with role AUTHOR (ordinal 0
 * for primary) or CO_AUTHOR (ordinal 1+ for co-authors).
 * <p>
 * <b>PR Links (R2):</b> Fetches associated pull requests from GitHub's
 * {@code Commit.associatedPullRequests(first:10)} GraphQL field and stores them in the
 * {@code commit_pull_request} join table.
 * <p>
 * <b>Overflow Handling:</b> Both connections include {@code pageInfo} in the query.
 * When a commit has more authors or associated PRs than the initial page fetch,
 * overflow records are collected during batch processing and individual follow-up
 * queries are issued per overflowed commit after all batches complete. This follows
 * the same two-phase pattern used by {@code GitHubPullRequestSyncService} for
 * reviews, threads, and project items.
 * <p>
 * This service runs separately from {@link CommitAuthorEnrichmentService} because it targets
 * all commits lacking contributor rows (not just those with unresolved emails).
 * <p>
 * <b>Why buildBatchQuery assembles a string:</b> the aliases
 * ({@code commit0: object(oid:"..."), commit1: object(oid:"...")}) are syntax, not values — no GraphQL
 * variable can stand in for an alias name, and the count varies per batch — so the envelope cannot be a
 * static document. Only the envelope is assembled: the per-commit selection set lives in
 * {@code graphql/github/fragments/CommitEnrichmentFields.graphql} and is appended verbatim, which is
 * what keeps every field name under the schema validation a checked-in document gets. SHA values are
 * validated against {@link #SHA_PATTERN} before interpolation to prevent injection.
 * <p>
 * <b>Transactions:</b> GitHub is asked with no transaction open. Each commit's rows are written in one short
 * transaction: a commit whose write fails keeps no contributor row, so the next run enriches it again.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class CommitMetadataEnrichmentService {

    /** Timeout for batch GraphQL queries (multiple commits per request). */
    private static final Duration GRAPHQL_BATCH_TIMEOUT = Duration.ofSeconds(60);

    /** Timeout for single-commit follow-up GraphQL queries. */
    private static final Duration GRAPHQL_TIMEOUT = Duration.ofSeconds(30);

    /**
     * Maximum number of commit SHAs to batch in a single GraphQL query.
     */
    private static final int BATCH_SIZE = 50;

    /** Maximum retry attempts for GraphQL error classification. */
    private static final int MAX_RETRY_ATTEMPTS = 3;

    /**
     * Initial page size for the authors connection. Most commits have 1-3 authors.
     *
     * <p>Must equal the {@code authors(first:)} argument in {@code CommitEnrichmentFields.graphql}: the
     * overflow follow-up starts counting from this number, so a disagreement silently re-fetches or skips
     * authors. Pinned by {@code CommitMetadataEnrichmentServiceQueryTest}.
     */
    static final int AUTHORS_PAGE_SIZE = 10;

    /**
     * Initial page size for the associated pull requests connection. Most commits link to 1-5 PRs.
     *
     * <p>Must equal the {@code associatedPullRequests(first:)} argument in the fragment, for the same
     * reason as {@link #AUTHORS_PAGE_SIZE}.
     */
    static final int ASSOCIATED_PRS_PAGE_SIZE = 10;

    private static final String COMMIT_ENRICHMENT_FRAGMENT = loadCommitEnrichmentFragment();

    /** Maximum pages to fetch in follow-up pagination to prevent runaway loops. */
    private static final int MAX_FOLLOW_UP_PAGES = 10;

    /** Pattern to validate SHA-1 hex strings. */
    private static final Pattern SHA_PATTERN = Pattern.compile("^[0-9a-f]{40}$");

    /** Type reference for deserializing GraphQL fields as {@code Map<String, Object>} without unchecked casts. */
    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE_REF =
            new ParameterizedTypeReference<>() {};

    private final CommitRepository commitRepository;
    private final CommitContributorRepository contributorRepository;
    private final GitHubGraphQlClientProvider graphQlClientProvider;
    private final GitHubGraphQlSyncCoordinator graphQlSyncCoordinator;
    private final GitHubExceptionClassifier exceptionClassifier;
    private final SourceWrites sourceWrites;
    private final ErasedCommitActors erasedActors;

    /**
     * Tracks a commit whose {@code authors} connection overflowed the initial page.
     * Stores the commit database ID, SHA (for the follow-up query), the end cursor
     * to continue pagination from, the authored text that waits for the remaining
     * pages, or {@code null} when it must stay as stored, and the account ids of the
     * actors seen so far.
     */
    private record CommitWithAuthorCursor(
            Long commitId,
            String sha,
            String endCursor,
            @Nullable AuthoredText pendingText,
            Actors actors) {}

    /**
     * What enrichment learned about a commit's actors (#6189): whether its text must stay as stored, because an actor
     * is erased or the actor list cannot rule one out, which actors are erased and under which emails, and the account
     * ids of the other actors.
     */
    private static final class Actors {
        private final boolean answerIsWhole;

        private boolean keepStoredText;
        private boolean authorErased;
        private boolean coAuthorErased;
        private boolean committerErased;
        private final Set<String> erasedEmails = new HashSet<>();
        private final Set<Long> subjects = new HashSet<>();

        private Actors(boolean answerIsWhole) {
            this.answerIsWhole = answerIsWhole;
        }

        /** Whether GitHub says that the actor has no account. Beside an error, a missing user says nothing. */
        private boolean noAccount(Map<?, ?> actor) {
            return answerIsWhole && actor.get("user") == null;
        }

        private void addErasedAuthor(int ordinal, @Nullable String email) {
            if (ordinal == 0) authorErased = true;
            else coAuthorErased = true;
            addErased(email);
        }

        private void addErasedCommitter(@Nullable String email) {
            committerErased = true;
            addErased(email);
        }

        private void addErased(@Nullable String email) {
            keepStoredText = true;
            if (email != null) erasedEmails.add(email);
        }

        private boolean namesErased() {
            return authorErased || coAuthorErased || committerErased;
        }

        private void add(@Nullable Long subject) {
            if (subject != null) {
                subjects.add(subject);
            }
        }
    }

    /** The headline and body of a commit, which can name an erased person (#6189). */
    private record AuthoredText(
            @Nullable String headline, @Nullable String body) {

        private static AuthoredText from(Map<String, Object> commitData) {
            // R1: Use dedicated messageBody field from GraphQL instead of extracting from full message
            return new AuthoredText(
                    normalizeString(commitData.get("messageHeadline")), normalizeString(commitData.get("messageBody")));
        }
    }

    /**
     * Tracks a commit whose {@code associatedPullRequests} connection overflowed the initial page.
     * Stores the commit database ID, SHA (for the follow-up query), repository ID (for PR linking),
     * and the end cursor to continue pagination from.
     */
    private record CommitWithPrCursor(Long commitId, String sha, Long repositoryId, String endCursor) {}

    /**
     * Result of processing a single batch, carrying both the count of processed commits
     * any overflow records that need follow-up pagination, and the emails of erased people, each with a commit
     * that names it.
     */
    private record BatchProcessingResult(
            int processedCount,
            List<CommitWithAuthorCursor> authorOverflows,
            List<CommitWithPrCursor> prOverflows,
            Map<String, Long> commitByErasedEmail) {}

    /** The overflow records of one stored commit, for follow-up pagination, and the emails of its erased actors. */
    private record StoredCommit(
            Long commitId,
            Set<String> erasedEmails,
            @Nullable CommitWithAuthorCursor authorOverflow,
            @Nullable CommitWithPrCursor prOverflow) {}

    /**
     * Enriches commits with contributor data and PR links for a repository.
     * <p>
     * Finds commits that have no contributor rows yet (indicating they haven't been
     * enriched for multi-author data), fetches authors and associated PRs via GraphQL,
     * and upserts the results. After all batches complete, issues individual follow-up
     * queries for any commits whose connections overflowed the initial page.
     *
     * @param repositoryId  the repository database ID
     * @param nameWithOwner the repository name with owner (e.g. "owner/repo")
     * @param scopeId       the scope ID for GraphQL client authentication
     * @return the number of commits enriched
     */
    public int enrichCommitMetadata(Long repositoryId, String nameWithOwner, @Nullable Long scopeId) {
        if (scopeId == null) {
            log.debug("Skipping commit metadata enrichment: reason=noScopeId, repoId={}", repositoryId);
            return 0;
        }

        // Find SHAs of commits without any contributor rows
        List<String> unenrichedShas = commitRepository.findShasWithoutContributorsByRepositoryId(repositoryId);

        if (unenrichedShas.isEmpty()) {
            log.debug("No commits need metadata enrichment: repoId={}", repositoryId);
            return 0;
        }

        // Validate SHAs
        List<String> validShas = unenrichedShas.stream()
                .filter(sha -> SHA_PATTERN.matcher(sha).matches())
                .toList();

        if (validShas.isEmpty()) {
            return 0;
        }

        log.debug(
                "Enriching {} commits with metadata: repoId={}, repo={}",
                validShas.size(),
                repositoryId,
                nameWithOwner);

        String[] parts = nameWithOwner.split("/", 2);
        if (parts.length != 2) {
            log.warn("Invalid nameWithOwner format: {}", nameWithOwner);
            return 0;
        }
        String owner = parts[0];
        String repoName = parts[1];

        SourceGrant grant = sourceWrites.begin(scopeId, IntegrationKind.GITHUB);
        int enriched = 0;
        List<CommitWithAuthorCursor> allAuthorOverflows = new ArrayList<>();
        List<CommitWithPrCursor> allPrOverflows = new ArrayList<>();
        // One removal per email and run: it reads every commit of the provider.
        Set<String> removedEmails = new HashSet<>();

        // Phase 1: Process all batches, collecting overflow records
        for (int batchStart = 0; batchStart < validShas.size(); batchStart += BATCH_SIZE) {
            int batchEnd = Math.min(batchStart + BATCH_SIZE, validShas.size());
            List<String> batch = validShas.subList(batchStart, batchEnd);

            // Check rate limit before each batch
            if (graphQlClientProvider.isRateLimitCritical(scopeId)) {
                if (!graphQlSyncCoordinator.waitForRateLimitIfNeeded(
                        scopeId, "commit metadata enrichment", "repo", nameWithOwner, log)) {
                    log.warn(
                            "Aborting commit metadata enrichment due to rate limit: repo={}, processed={}/{}",
                            nameWithOwner,
                            batchStart,
                            validShas.size());
                    break;
                }
            }

            BatchProcessingResult result = fetchAndProcessBatch(
                    sourceWrites.renewed(grant), owner, repoName, scopeId, batch, repositoryId, nameWithOwner);
            enriched += result.processedCount();
            allAuthorOverflows.addAll(result.authorOverflows());
            allPrOverflows.addAll(result.prOverflows());
            result.commitByErasedEmail().forEach((email, commitId) -> {
                if (removedEmails.add(email)) erasedActors.removeEmail(commitId, email);
            });
        }

        // Phase 2: Follow-up pagination for overflowed author connections
        if (!allAuthorOverflows.isEmpty()) {
            log.debug(
                    "Starting follow-up author pagination: repo={}, commitCount={}",
                    nameWithOwner,
                    allAuthorOverflows.size());
            for (CommitWithAuthorCursor overflow : allAuthorOverflows) {
                fetchRemainingAuthors(sourceWrites.renewed(grant), owner, repoName, scopeId, overflow, nameWithOwner);
            }
        }

        // Phase 3: Follow-up pagination for overflowed associatedPullRequests connections
        if (!allPrOverflows.isEmpty()) {
            log.debug(
                    "Starting follow-up associatedPullRequests pagination: repo={}, commitCount={}",
                    nameWithOwner,
                    allPrOverflows.size());
            for (CommitWithPrCursor overflow : allPrOverflows) {
                fetchRemainingPullRequests(
                        sourceWrites.renewed(grant), owner, repoName, scopeId, overflow, nameWithOwner);
            }
        }

        log.info(
                "Completed commit metadata enrichment: repoId={}, enriched={}/{}, authorOverflows={}, prOverflows={}",
                repositoryId,
                enriched,
                validShas.size(),
                allAuthorOverflows.size(),
                allPrOverflows.size());
        return enriched;
    }

    /**
     * Fetches a single batch of commit metadata via GraphQL and processes the results.
     *
     * @return a {@link BatchProcessingResult} with the count and any overflow records
     */
    private BatchProcessingResult fetchAndProcessBatch(
            SourceGrant grant,
            String owner,
            String repoName,
            Long scopeId,
            List<String> batch,
            Long repositoryId,
            String nameWithOwner) {
        String queryString = buildBatchQuery(owner, repoName, batch);
        BatchProcessingResult emptyResult = new BatchProcessingResult(0, List.of(), List.of(), Map.of());

        int retryAttempt = 0;
        while (retryAttempt <= MAX_RETRY_ATTEMPTS) {
            try {
                var client = graphQlClientProvider.forScope(scopeId, GRAPHQL_BATCH_TIMEOUT);
                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.document(queryString));

                if (response == null || !response.isValid()) {
                    ClassificationResult classification = graphQlSyncCoordinator.classifyGraphQlErrors(response);
                    if (classification != null) {
                        if (graphQlSyncCoordinator.handleGraphQlClassification(new GraphQlClassificationContext(
                                classification,
                                retryAttempt,
                                MAX_RETRY_ATTEMPTS,
                                "commit metadata enrichment",
                                "repo",
                                nameWithOwner,
                                log))) {
                            retryAttempt++;
                            continue;
                        }
                        break;
                    }
                    log.warn(
                            "Invalid GraphQL response for commit metadata enrichment: repo={}, errors={}",
                            nameWithOwner,
                            response != null ? response.getErrors() : "null");
                    break;
                }

                return processResponse(grant, response, batch, repositoryId, nameWithOwner);
            } catch (ConnectionEndedException e) {
                throw e;
            } catch (Exception e) {
                ClassificationResult classification = exceptionClassifier.classifyWithDetails(e);
                if (graphQlSyncCoordinator.handleGraphQlClassification(new GraphQlClassificationContext(
                        classification,
                        retryAttempt,
                        MAX_RETRY_ATTEMPTS,
                        "commit metadata enrichment",
                        "repo",
                        nameWithOwner,
                        log))) {
                    retryAttempt++;
                    continue;
                }
                break;
            }
        }

        return emptyResult;
    }

    /**
     * Builds the batched GraphQL query: one {@code commitN} alias per SHA, each spreading the checked-in
     * {@code CommitEnrichmentFields} fragment, with the fragment text appended once at the end.
     *
     * <p>Static and package-private so the assembled string can be parsed and validated against the
     * vendor schema in a unit test — the one part of this request that no {@code .graphql} document can
     * cover, because the alias count is a runtime value.
     */
    static String buildBatchQuery(String owner, String repoName, List<String> shas) {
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
                    .append("\") { ...")
                    .append(GitHubGraphQlFragments.COMMIT_ENRICHMENT_FIELDS_NAME)
                    .append(" }\n");
        }

        sb.append("  }\n");
        sb.append("}\n");
        sb.append(commitEnrichmentFragment());
        return sb.toString();
    }

    /**
     * The fragment document, read once. A failure here means the resource is missing from the packaged
     * jar, which would otherwise surface as a GraphQL validation error from GitHub on every batch.
     */
    private static String loadCommitEnrichmentFragment() {
        ClassPathResource resource = new ClassPathResource(GitHubGraphQlFragments.COMMIT_ENRICHMENT_FIELDS_RESOURCE);
        try (InputStream in = resource.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Missing GraphQL fragment " + GitHubGraphQlFragments.COMMIT_ENRICHMENT_FIELDS_RESOURCE, e);
        }
    }

    static String commitEnrichmentFragment() {
        return COMMIT_ENRICHMENT_FRAGMENT;
    }

    /**
     * Processes a GraphQL response, upserting contributors, PR links, and enrichment metadata.
     * Collects overflow records for connections that need follow-up pagination.
     *
     * @return a {@link BatchProcessingResult} with the count and overflow records
     */
    private BatchProcessingResult processResponse(
            SourceGrant grant,
            ClientGraphQlResponse response,
            List<String> batch,
            Long repositoryId,
            String nameWithOwner) {
        int processed = 0;
        List<CommitWithAuthorCursor> authorOverflows = new ArrayList<>();
        List<CommitWithPrCursor> prOverflows = new ArrayList<>();
        Map<String, Long> commitByErasedEmail = new HashMap<>();

        for (int i = 0; i < batch.size(); i++) {
            String sha = batch.get(i);
            String fieldPath = "repository.commit" + i;

            try {
                ClientResponseField field = response.field(fieldPath);
                if (field.getValue() == null) {
                    log.debug("Commit not found on GitHub for metadata enrichment: sha={}", sha);
                    continue;
                }

                Map<String, Object> commitData = field.toEntity(MAP_TYPE_REF);
                if (commitData == null) {
                    continue;
                }

                var actors = new Actors(CommitAuthorEnrichmentService.isWhole(response, i));
                StoredCommit stored = sourceWrites.write(
                        grant, () -> storeCommit(commitData, sha, repositoryId, nameWithOwner, actors));
                if (stored == null) {
                    continue;
                }
                if (stored.authorOverflow() != null) {
                    authorOverflows.add(stored.authorOverflow());
                }
                if (stored.prOverflow() != null) {
                    prOverflows.add(stored.prOverflow());
                }
                stored.erasedEmails().forEach(email -> commitByErasedEmail.putIfAbsent(email, stored.commitId()));
                processed++;
            } catch (ConnectionEndedException e) {
                throw e;
            } catch (Exception e) {
                // The commit keeps no contributor row and is enriched again next run; warn so a repeat is visible.
                log.warn(
                        "Failed to store metadata for commit, retrying next run: sha={}, error={}",
                        sha,
                        e.getClass().getSimpleName());
            }
        }

        return new BatchProcessingResult(processed, authorOverflows, prOverflows, commitByErasedEmail);
    }

    /**
     * Stores one commit's contributors, pull request links and metadata. The caller runs it in one transaction.
     *
     * @return the commit's overflow records, or {@code null} if the commit is not in the database
     */
    private @Nullable StoredCommit storeCommit(
            Map<String, Object> commitData, String sha, Long repositoryId, String nameWithOwner, Actors actors) {
        var commitOpt = commitRepository.findByShaAndRepositoryId(sha, repositoryId);
        if (commitOpt.isEmpty()) {
            log.debug("Commit not found in database: sha={}, repoId={}", sha, repositoryId);
            return null;
        }
        Long commitId = commitOpt.get().getId();
        String context = "commit " + sha.substring(0, 7) + " in " + nameWithOwner;

        // A commit that names an erased person stores no row for them and loses their part of it (#6189, #6850).
        CommitWithAuthorCursor authorOverflow = processAuthors(commitData, commitId, sha, context, actors);
        processCommitter(commitData, commitId, actors);
        CommitWithPrCursor prOverflow = processAssociatedPullRequests(commitData, commitId, sha, repositoryId, context);
        AuthoredText text = actors.keepStoredText ? null : AuthoredText.from(commitData);
        if (authorOverflow != null) {
            // The text waits until the remaining author pages show that they name no erased person.
            authorOverflow = new CommitWithAuthorCursor(
                    authorOverflow.commitId(), authorOverflow.sha(), authorOverflow.endCursor(), text, actors);
            text = null;
        } else if (text != null && !erasedActors.holdNoneErased(commitId, actors.subjects)) {
            // The rows above name the actor. Without them the commit waits for the next run, which knows who is erased.
            throw new IllegalStateException("An actor of the commit was erased while its data was stored");
        }
        updateEnrichmentMetadata(commitData, commitId, text);
        if (actors.namesErased()) {
            erasedActors.remove(commitId, actors.authorErased, actors.coAuthorErased, actors.committerErased);
        }
        return new StoredCommit(commitId, Set.copyOf(actors.erasedEmails), authorOverflow, prOverflow);
    }

    /**
     * Extracts authors from the GraphQL response and upserts them as CommitContributor rows.
     *
     * @return a {@link CommitWithAuthorCursor} if the connection overflowed, null otherwise
     */
    @Nullable
    private CommitWithAuthorCursor processAuthors(
            Map<String, Object> commitData, Long commitId, String sha, String context, Actors actors) {
        Object authorsObj = commitData.get("authors");
        if (!(authorsObj instanceof Map<?, ?> authorsMap)) {
            actors.keepStoredText = true;
            return null;
        }

        Integer totalCount = extractInteger(authorsMap.get("totalCount"));
        Object nodesObj = authorsMap.get("nodes");
        if (!(nodesObj instanceof List<?> nodes)) {
            actors.keepStoredText = true;
            return null;
        }

        // Detect overflow using centralized detector
        boolean overflowed = false;
        if (totalCount != null) {
            overflowed = GraphQlConnectionOverflowDetector.check("authors", nodes.size(), totalCount, context);
        }

        // Upsert all authors from this page
        for (int ordinal = 0; ordinal < nodes.size(); ordinal++) {
            Object nodeObj = nodes.get(ordinal);
            if (!(nodeObj instanceof Map<?, ?> authorNode)) {
                // An author GitHub could not return can be an erased person.
                actors.keepStoredText = true;
                continue;
            }

            String email = normalizeString(authorNode.get("email"));
            String name = normalizeString(authorNode.get("name"));
            // Resolve user ID if available; an erased account counts even without an email
            Long nativeUserId = extractNativeUserId(authorNode);
            if (erasedActors.erased(commitId, nativeUserId, email, actors.noAccount(authorNode))) {
                actors.addErasedAuthor(ordinal, email);
                continue;
            }
            actors.add(erasedActors.subject(nativeUserId, email));
            if (email == null) {
                continue;
            }

            String role = ordinal == 0 ? CommitContributor.Role.AUTHOR.name() : CommitContributor.Role.CO_AUTHOR.name();

            contributorRepository.upsertContributorByNativeUserId(commitId, nativeUserId, role, name, email, ordinal);
        }

        // Return overflow record if pagination is needed
        if (overflowed) {
            String endCursor = extractEndCursor(authorsMap);
            if (endCursor != null) {
                return new CommitWithAuthorCursor(commitId, sha, endCursor, null, actors);
            }
        }
        if (overflowed || !lastPage(authorsMap)) {
            // Authors that cannot be fetched can include an erased person.
            actors.keepStoredText = true;
        }

        return null;
    }

    /**
     * Extracts the committer from the GraphQL response and upserts as a COMMITTER contributor.
     */
    private void processCommitter(Map<String, Object> commitData, Long commitId, Actors actors) {
        Object committerObj = commitData.get("committer");
        if (!(committerObj instanceof Map<?, ?> committerMap)) {
            // A committer GitHub could not return can be an erased person.
            actors.keepStoredText = true;
            return;
        }

        String email = normalizeString(committerMap.get("email"));
        String name = normalizeString(committerMap.get("name"));
        Long nativeUserId = extractNativeUserId(committerMap);
        if (erasedActors.erased(commitId, nativeUserId, email, actors.noAccount(committerMap))) {
            actors.addErasedCommitter(email);
            return;
        }
        actors.add(erasedActors.subject(nativeUserId, email));
        if (email == null) {
            return;
        }

        contributorRepository.upsertContributorByNativeUserId(
                commitId, nativeUserId, CommitContributor.Role.COMMITTER.name(), name, email, 0);
    }

    /**
     * Extracts associated PR numbers and links them to the commit.
     *
     * @return a {@link CommitWithPrCursor} if the connection overflowed, null otherwise
     */
    @Nullable
    private CommitWithPrCursor processAssociatedPullRequests(
            Map<String, Object> commitData, Long commitId, String sha, Long repositoryId, String context) {
        Object prObj = commitData.get("associatedPullRequests");
        if (!(prObj instanceof Map<?, ?> prMap)) {
            return null;
        }

        Integer totalCount = extractInteger(prMap.get("totalCount"));
        Object nodesObj = prMap.get("nodes");
        if (!(nodesObj instanceof List<?> nodes)) {
            return null;
        }

        // Detect overflow using centralized detector
        boolean overflowed = false;
        if (totalCount != null) {
            overflowed = GraphQlConnectionOverflowDetector.check(
                    "associatedPullRequests", nodes.size(), totalCount, context);
        }

        // Link all PRs from this page
        List<Integer> prNumbers = new ArrayList<>();
        for (Object nodeObj : nodes) {
            if (!(nodeObj instanceof Map<?, ?> prNode)) {
                continue;
            }
            Object numberObj = prNode.get("number");
            if (numberObj instanceof Number num) {
                prNumbers.add(num.intValue());
            }
        }

        if (!prNumbers.isEmpty()) {
            commitRepository.linkCommitToPullRequests(commitId, repositoryId, prNumbers);
        }

        // Return overflow record if pagination is needed
        if (overflowed) {
            String endCursor = extractEndCursor(prMap);
            if (endCursor != null) {
                return new CommitWithPrCursor(commitId, sha, repositoryId, endCursor);
            }
        }

        return null;
    }

    // Follow-up pagination methods

    /**
     * Fetches remaining authors for a single commit whose authors connection overflowed.
     * Issues cursor-based paginated queries until all authors are fetched.
     */
    private void fetchRemainingAuthors(
            SourceGrant grant,
            String owner,
            String repoName,
            Long scopeId,
            CommitWithAuthorCursor overflow,
            String nameWithOwner) {
        String cursor = overflow.endCursor();
        int totalFetched = AUTHORS_PAGE_SIZE; // Already fetched this many in the batch query
        int page = 0;
        boolean keepStoredText = false;
        boolean complete = false;

        while (cursor != null && page < MAX_FOLLOW_UP_PAGES) {
            page++;

            if (graphQlClientProvider.isRateLimitCritical(scopeId)) {
                if (!graphQlSyncCoordinator.waitForRateLimitIfNeeded(
                        scopeId, "commit author follow-up", "commit", overflow.sha(), log)) {
                    log.warn(
                            "Aborting author follow-up pagination due to rate limit: sha={}, fetched={}",
                            overflow.sha(),
                            totalFetched);
                    return;
                }
            }

            String query = buildSingleCommitAuthorsQuery(owner, repoName, overflow.sha(), cursor);
            Map<String, Object> authorsConnection = executeSingleCommitFollowUp(
                    query,
                    "object.authors",
                    scopeId,
                    nameWithOwner,
                    "author follow-up for " + overflow.sha().substring(0, 7));

            if (authorsConnection == null) {
                break;
            }

            Object nodesObj = authorsConnection.get("nodes");
            if (!(nodesObj instanceof List<?> nodes) || nodes.isEmpty()) {
                break;
            }

            // Upsert remaining authors with incrementing ordinals
            for (int i = 0; i < nodes.size(); i++) {
                Object nodeObj = nodes.get(i);
                if (!(nodeObj instanceof Map<?, ?> authorNode)) {
                    keepStoredText = true;
                    continue;
                }

                String email = normalizeString(authorNode.get("email"));
                String name = normalizeString(authorNode.get("name"));
                Long nativeUserId = extractNativeUserId(authorNode);
                // The follow-up read does not say whether its answer is whole. The author enrichment asks again.
                if (erasedActors.erased(overflow.commitId(), nativeUserId, email, false)) {
                    keepStoredText = true;
                    sourceWrites.write(grant, () -> {
                        erasedActors.remove(overflow.commitId(), false, true, false);
                        return null;
                    });
                    if (email != null) erasedActors.removeEmail(overflow.commitId(), email);
                    continue;
                }
                overflow.actors().add(erasedActors.subject(nativeUserId, email));
                if (email == null) {
                    continue;
                }
                int ordinal = totalFetched + i;
                String role = CommitContributor.Role.CO_AUTHOR.name(); // All follow-up authors are co-authors

                sourceWrites.write(grant, () -> {
                    contributorRepository.upsertContributorByNativeUserId(
                            overflow.commitId(), nativeUserId, role, name, email, ordinal);
                    return null;
                });
            }

            totalFetched += nodes.size();

            // Check if there are more pages
            if (hasNextPage(authorsConnection)) {
                cursor = extractEndCursor(authorsConnection);
            } else {
                cursor = null;
                complete = lastPage(authorsConnection);
            }
        }

        // Only a complete author list shows that the withheld text names no erased person.
        AuthoredText text = overflow.pendingText();
        if (complete && !keepStoredText && text != null) {
            writeAuthoredText(grant, overflow, text);
        }

        if (page >= MAX_FOLLOW_UP_PAGES && cursor != null) {
            log.warn(
                    "Hit max follow-up pages for commit authors: sha={}, pages={}, totalFetched={}",
                    overflow.sha(),
                    page,
                    totalFetched);
        }
    }

    /**
     * Fetches remaining associated pull requests for a single commit whose connection overflowed.
     * Issues cursor-based paginated queries until all PRs are fetched.
     */
    private void fetchRemainingPullRequests(
            SourceGrant grant,
            String owner,
            String repoName,
            Long scopeId,
            CommitWithPrCursor overflow,
            String nameWithOwner) {
        String cursor = overflow.endCursor();
        int totalFetched = ASSOCIATED_PRS_PAGE_SIZE; // Already fetched this many in the batch query
        int page = 0;

        while (cursor != null && page < MAX_FOLLOW_UP_PAGES) {
            page++;

            if (graphQlClientProvider.isRateLimitCritical(scopeId)) {
                if (!graphQlSyncCoordinator.waitForRateLimitIfNeeded(
                        scopeId, "commit PR follow-up", "commit", overflow.sha(), log)) {
                    log.warn(
                            "Aborting PR follow-up pagination due to rate limit: sha={}, fetched={}",
                            overflow.sha(),
                            totalFetched);
                    return;
                }
            }

            String query = buildSingleCommitPrsQuery(owner, repoName, overflow.sha(), cursor);
            Map<String, Object> prsConnection = executeSingleCommitFollowUp(
                    query,
                    "object.associatedPullRequests",
                    scopeId,
                    nameWithOwner,
                    "PR follow-up for " + overflow.sha().substring(0, 7));

            if (prsConnection == null) {
                break;
            }

            Object nodesObj = prsConnection.get("nodes");
            if (!(nodesObj instanceof List<?> nodes) || nodes.isEmpty()) {
                break;
            }

            // Link remaining PRs
            List<Integer> prNumbers = new ArrayList<>();
            for (Object nodeObj : nodes) {
                if (!(nodeObj instanceof Map<?, ?> prNode)) {
                    continue;
                }
                Object numberObj = prNode.get("number");
                if (numberObj instanceof Number num) {
                    prNumbers.add(num.intValue());
                }
            }

            if (!prNumbers.isEmpty()) {
                sourceWrites.write(grant, () -> {
                    commitRepository.linkCommitToPullRequests(overflow.commitId(), overflow.repositoryId(), prNumbers);
                    return null;
                });
            }

            totalFetched += nodes.size();

            // Check if there are more pages
            if (hasNextPage(prsConnection)) {
                cursor = extractEndCursor(prsConnection);
            } else {
                cursor = null;
            }
        }

        if (page >= MAX_FOLLOW_UP_PAGES && cursor != null) {
            log.warn(
                    "Hit max follow-up pages for commit PRs: sha={}, pages={}, totalFetched={}",
                    overflow.sha(),
                    page,
                    totalFetched);
        }
    }

    /**
     * Builds a GraphQL query to fetch a single commit's remaining authors after a cursor.
     */
    private static String buildSingleCommitAuthorsQuery(String owner, String repoName, String sha, String cursor) {
        return ("query {\n" + "  rateLimit { cost limit remaining resetAt }\n"
                + "  repository(owner: \""
                + owner
                + "\", name: \""
                + repoName
                + "\") {\n"
                + "    object(oid: \""
                + sha
                + "\") {\n"
                + "      ... on Commit {\n"
                + "        authors(first: "
                + AUTHORS_PAGE_SIZE
                + ", after: \""
                + cursor
                + "\") {\n"
                + "          totalCount\n"
                + "          pageInfo { hasNextPage endCursor }\n"
                + "          nodes {\n"
                + "            name\n"
                + "            email\n"
                + "            user { login databaseId }\n"
                + "          }\n"
                + "        }\n"
                + "      }\n"
                + "    }\n"
                + "  }\n"
                + "}\n");
    }

    /**
     * Builds a GraphQL query to fetch a single commit's remaining associated pull requests after a cursor.
     */
    private static String buildSingleCommitPrsQuery(String owner, String repoName, String sha, String cursor) {
        return ("query {\n" + "  rateLimit { cost limit remaining resetAt }\n"
                + "  repository(owner: \""
                + owner
                + "\", name: \""
                + repoName
                + "\") {\n"
                + "    object(oid: \""
                + sha
                + "\") {\n"
                + "      ... on Commit {\n"
                + "        associatedPullRequests(first: "
                + ASSOCIATED_PRS_PAGE_SIZE
                + ", after: \""
                + cursor
                + "\") {\n"
                + "          totalCount\n"
                + "          pageInfo { hasNextPage endCursor }\n"
                + "          nodes {\n"
                + "            number\n"
                + "          }\n"
                + "        }\n"
                + "      }\n"
                + "    }\n"
                + "  }\n"
                + "}\n");
    }

    /**
     * Executes a single-commit follow-up GraphQL query and extracts the connection field.
     *
     * @param queryString   the GraphQL query document
     * @param connectionPath the dot-separated path to the connection within {@code repository} (e.g. "object.authors")
     * @param scopeId       the scope ID for authentication
     * @param nameWithOwner the repo name for logging
     * @param description   human-readable description for logging
     * @return the connection as a Map, or null if the query failed
     */
    @Nullable
    private Map<String, Object> executeSingleCommitFollowUp(
            String queryString, String connectionPath, Long scopeId, String nameWithOwner, String description) {
        int retryAttempt = 0;
        while (retryAttempt <= MAX_RETRY_ATTEMPTS) {
            try {
                var client = graphQlClientProvider.forScope(scopeId, GRAPHQL_TIMEOUT);
                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.document(queryString));

                if (response == null || !response.isValid()) {
                    ClassificationResult classification = graphQlSyncCoordinator.classifyGraphQlErrors(response);
                    if (classification != null) {
                        if (graphQlSyncCoordinator.handleGraphQlClassification(new GraphQlClassificationContext(
                                classification,
                                retryAttempt,
                                MAX_RETRY_ATTEMPTS,
                                description,
                                "repo",
                                nameWithOwner,
                                log))) {
                            retryAttempt++;
                            continue;
                        }
                        break;
                    }
                    log.warn(
                            "Invalid GraphQL response for {}: repo={}, errors={}",
                            description,
                            nameWithOwner,
                            response != null ? response.getErrors() : "null");
                    break;
                }

                String fullPath = "repository." + connectionPath;
                ClientResponseField field = response.field(fullPath);
                if (field.getValue() == null) {
                    return null;
                }

                return field.toEntity(MAP_TYPE_REF);
            } catch (Exception e) {
                ClassificationResult classification = exceptionClassifier.classifyWithDetails(e);
                if (graphQlSyncCoordinator.handleGraphQlClassification(new GraphQlClassificationContext(
                        classification, retryAttempt, MAX_RETRY_ATTEMPTS, description, "repo", nameWithOwner, log))) {
                    retryAttempt++;
                    continue;
                }
                break;
            }
        }

        return null;
    }

    // Enrichment metadata

    /**
     * Extracts enrichment metadata from the GraphQL response and updates the commit.
     * <p>
     * Uses COALESCE in the repository query so null values don't overwrite existing data.
     * This is important for backfilling webhook-delivered commits where some fields
     * (e.g. additions, deletions) may have been 0 from the webhook but have real values
     * from GraphQL.
     */
    private void updateEnrichmentMetadata(Map<String, Object> commitData, Long commitId, @Nullable AuthoredText text) {
        // Additions, deletions, changedFiles
        Integer additions = extractInteger(commitData.get("additions"));
        Integer deletions = extractInteger(commitData.get("deletions"));
        Integer changedFiles = extractInteger(commitData.get("changedFilesIfAvailable"));

        // Timestamps
        Instant authoredAt = parseInstant(commitData.get("authoredDate"));
        Instant committedAt = parseInstant(commitData.get("committedDate"));

        // URL
        String url = normalizeString(commitData.get("url"));

        // R2: Expanded signature verification
        Boolean signatureValid = null;
        String signatureState = null;
        Boolean signatureWasSignedByGitHub = null;
        Object signatureObj = commitData.get("signature");
        if (signatureObj instanceof Map<?, ?> signatureMap) {
            Object isValidObj = signatureMap.get("isValid");
            if (isValidObj instanceof Boolean b) {
                signatureValid = b;
            }
            signatureState = normalizeString(signatureMap.get("state"));
            signatureWasSignedByGitHub = extractBoolean(signatureMap.get("wasSignedByGitHub"));
        }

        // Boolean flags
        Boolean authoredByCommitter = extractBoolean(commitData.get("authoredByCommitter"));
        Boolean committedViaWeb = extractBoolean(commitData.get("committedViaWeb"));

        // R3: Parent count and parent SHAs
        Integer parentCount = null;
        String parentShas = null;
        Object parentsObj = commitData.get("parents");
        if (parentsObj instanceof Map<?, ?> parentsMap) {
            parentCount = extractInteger(parentsMap.get("totalCount"));
            Object nodesObj = parentsMap.get("nodes");
            if (nodesObj instanceof List<?> nodes && !nodes.isEmpty()) {
                List<String> oids = new ArrayList<>();
                for (Object nodeObj : nodes) {
                    if (nodeObj instanceof Map<?, ?> nodeMap) {
                        String oid = normalizeString(nodeMap.get("oid"));
                        if (oid != null) {
                            oids.add(oid);
                        }
                    }
                }
                if (!oids.isEmpty()) {
                    parentShas = String.join(",", oids);
                }
            }
        }

        // R4: CI status check rollup
        String statusCheckRollupState = null;
        Object rollupObj = commitData.get("statusCheckRollup");
        if (rollupObj instanceof Map<?, ?> rollupMap) {
            statusCheckRollupState = normalizeString(rollupMap.get("state"));
        }

        // R6: Organizational commit attribution (direct Organization field, not a connection)
        String onBehalfOfLogin = null;
        Object onBehalfOfObj = commitData.get("onBehalfOf");
        if (onBehalfOfObj instanceof Map<?, ?> onBehalfOfMap) {
            onBehalfOfLogin = normalizeString(onBehalfOfMap.get("login"));
        }

        // Without text, the update keeps the stored values: the text stays as the erasure left it.
        commitRepository.updateEnrichmentMetadata(
                commitId,
                additions,
                deletions,
                changedFiles,
                authoredAt,
                committedAt,
                text == null ? null : text.headline(),
                text == null ? null : text.body(),
                url,
                signatureValid,
                authoredByCommitter,
                committedViaWeb,
                parentCount,
                signatureState,
                signatureWasSignedByGitHub,
                parentShas,
                statusCheckRollupState,
                onBehalfOfLogin);
    }

    /**
     * Writes the text that waited for a commit's remaining author pages; every other column keeps its value. The hold
     * refuses an actor that an erasure restricted while the pages were fetched. A failure keeps the stored text and
     * lets the other commits' follow-ups run.
     */
    private void writeAuthoredText(SourceGrant grant, CommitWithAuthorCursor overflow, AuthoredText text) {
        try {
            sourceWrites.write(grant, () -> {
                if (erasedActors.holdNoneErased(overflow.commitId(), overflow.actors().subjects)) {
                    commitRepository.updateEnrichmentMetadata(
                            overflow.commitId(),
                            null,
                            null,
                            null,
                            null,
                            null,
                            text.headline(),
                            text.body(),
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null);
                }
                return null;
            });
        } catch (ConnectionEndedException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn(
                    "Failed to store commit text after author follow-up, keeping the stored text: sha={}, error={}",
                    overflow.sha(),
                    e.getClass().getSimpleName());
        }
    }

    // Utility methods

    /**
     * Extracts the user's database ID from a GitActor node.
     */
    @Nullable
    private Long extractNativeUserId(Map<?, ?> actorMap) {
        Object userObj = actorMap.get("user");
        if (!(userObj instanceof Map<?, ?> userMap)) {
            return null;
        }
        Object databaseIdObj = userMap.get("databaseId");
        if (databaseIdObj instanceof Number num) {
            return num.longValue();
        }
        return null;
    }

    /**
     * Extracts the {@code pageInfo.endCursor} from a connection map.
     */
    @Nullable
    private static String extractEndCursor(Map<?, ?> connectionMap) {
        Object pageInfoObj = connectionMap.get("pageInfo");
        if (!(pageInfoObj instanceof Map<?, ?> pageInfo)) {
            return null;
        }
        Object endCursorObj = pageInfo.get("endCursor");
        if (endCursorObj instanceof String s && !s.isEmpty()) {
            return s;
        }
        return null;
    }

    /** Whether GitHub says this page is the connection's last one; a missing answer is not. */
    private static boolean lastPage(Map<?, ?> connectionMap) {
        return connectionMap.get("pageInfo") instanceof Map<?, ?> pageInfo
                && Boolean.FALSE.equals(pageInfo.get("hasNextPage"));
    }

    /**
     * Checks the {@code pageInfo.hasNextPage} from a connection map.
     */
    private static boolean hasNextPage(Map<?, ?> connectionMap) {
        Object pageInfoObj = connectionMap.get("pageInfo");
        if (!(pageInfoObj instanceof Map<?, ?> pageInfo)) {
            return false;
        }
        Object hasNext = pageInfo.get("hasNextPage");
        return Boolean.TRUE.equals(hasNext);
    }

    private static @Nullable String normalizeString(@Nullable Object value) {
        return CommitUtils.normalizeString(value);
    }

    @Nullable
    private static Integer extractInteger(@Nullable Object value) {
        if (value instanceof Number num) {
            return num.intValue();
        }
        return null;
    }

    @Nullable
    private static Boolean extractBoolean(@Nullable Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        return null;
    }

    @Nullable
    private static Instant parseInstant(@Nullable Object value) {
        if (!(value instanceof String s) || s.isEmpty()) {
            return null;
        }
        try {
            return Instant.parse(s);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}

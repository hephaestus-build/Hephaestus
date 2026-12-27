package de.tum.cit.aet.hephaestus.work.scm.github.commit;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.Commit;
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
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.GitHubGraphQlFragments;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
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
 * A sync retries incomplete reads from the first page. Contributor and pull request writes are idempotent.
 * GitHub is asked outside transactions, including when either connection has more pages.
 * <p>
 * <b>Why buildBatchQuery assembles a string:</b> the aliases
 * ({@code commit0: object(oid:"..."), commit1: object(oid:"...")}) are syntax, not values — no GraphQL
 * variable can stand in for an alias name, and the count varies per batch — so the envelope cannot be a
 * static document. Only the envelope is assembled: the per-commit selection set lives in
 * {@code graphql/github/fragments/CommitEnrichmentFields.graphql} and is appended verbatim, which is
 * what keeps every field name under the schema validation a checked-in document gets. SHA values are
 * validated against {@link #SHA_PATTERN} before interpolation to prevent injection.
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
    static final int BATCH_SIZE = 50;

    /** Maximum retry attempts for GraphQL error classification. */
    private static final int MAX_RETRY_ATTEMPTS = 3;

    /** Follow-up queries use the same page sizes as CommitEnrichmentFields.graphql. */
    static final int AUTHORS_PAGE_SIZE = 10;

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

    /** A missing page or cursor cannot prove that the connection ended. */
    private record Page(List<?> nodes, @Nullable String next, boolean valid) {
        private static Page read(@Nullable Object value, int offset, boolean answered) {
            if (!(value instanceof Map<?, ?> connection) || !(connection.get("nodes") instanceof List<?> nodes)) {
                return new Page(List.of(), null, false);
            }
            if (!(connection.get("pageInfo") instanceof Map<?, ?> info)) return new Page(nodes, null, false);
            if (Boolean.FALSE.equals(info.get("hasNextPage"))) {
                Integer total = extractInteger(connection.get("totalCount"));
                return new Page(nodes, null, answered && (total == null || offset + nodes.size() == total));
            }
            if (Boolean.TRUE.equals(info.get("hasNextPage"))
                    && !nodes.isEmpty()
                    && info.get("endCursor") instanceof String cursor
                    && !cursor.isBlank()) {
                return new Page(nodes, cursor, answered);
            }
            return new Page(nodes, null, false);
        }
    }

    /**
     * What enrichment learned about a commit's actors (#6189): whether its text must stay as stored, because an actor
     * is erased or the actor list cannot rule one out, which actors are erased and under which emails, and the account
     * ids of the other actors.
     */
    private static final class Actors {
        private final boolean whole;
        private boolean keepStoredText;
        private boolean authorErased;
        private boolean coAuthorErased;
        private boolean committerErased;
        private final Set<String> erasedEmails = new HashSet<>();
        private final Set<Long> subjects = new HashSet<>();

        private Actors(boolean whole) {
            this.whole = whole;
        }

        // Beside an error, a missing user cannot prove that the actor has no account.
        private boolean noAccount(Map<?, ?> actor) {
            return whole && actor.get("user") == null;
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

    private record StoredCommit(
            Long commitId,
            String sha,
            Actors actors,
            @Nullable AuthoredText pendingText,
            Page authors,
            Page pullRequests,
            boolean valid) {
        boolean needsFollowUp() {
            return authors.next() != null || pullRequests.next() != null || !actors.erasedEmails.isEmpty();
        }

        Commit.MetadataState result(Commit.MetadataState authorResult, Commit.MetadataState prResult) {
            if (!valid || authorResult == Commit.MetadataState.FAILED || prResult == Commit.MetadataState.FAILED) {
                return Commit.MetadataState.FAILED;
            }
            if (authorResult == Commit.MetadataState.PAGE_LIMIT || prResult == Commit.MetadataState.PAGE_LIMIT) {
                return Commit.MetadataState.PAGE_LIMIT;
            }
            return Commit.MetadataState.COMPLETED;
        }
    }

    /** A webhook does not start a backfill for each commit of a push. */
    int enrichNewCommits(Long repositoryId, String nameWithOwner, Long scopeId) {
        return enrichCommitMetadata(repositoryId, nameWithOwner, scopeId, 0);
    }

    /** Returns the number of commits whose first page was stored. */
    public int enrichCommitMetadata(Long repositoryId, String nameWithOwner, @Nullable Long scopeId) {
        return enrichCommitMetadata(repositoryId, nameWithOwner, scopeId, BATCH_SIZE);
    }

    private int enrichCommitMetadata(Long repositoryId, String nameWithOwner, @Nullable Long scopeId, int legacyLimit) {
        if (scopeId == null) {
            log.debug("Skipping commit metadata enrichment: reason=noScopeId, repoId={}", repositoryId);
            return 0;
        }

        List<String> unenrichedShas = commitRepository.findShasForMetadata(repositoryId, legacyLimit);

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
        // One removal per email and run: it reads every commit of the provider.
        Set<String> removedEmails = new HashSet<>();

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

            SourceGrant batchGrant = sourceWrites.renewed(grant);
            ClientGraphQlResponse response = fetchBatch(owner, repoName, scopeId, batch, nameWithOwner);
            if (response == null) {
                recordResult(batchGrant, repositoryId, batch, Commit.MetadataState.FAILED);
                continue;
            }

            // Finish the writes authorized by the batch before a follow-up can wait for a new credential.
            var remaining = new ArrayList<StoredCommit>();
            for (int i = 0; i < batch.size(); i++) {
                String sha = batch.get(i);
                try {
                    ClientResponseField field = response.field("repository.commit" + i);
                    Map<String, Object> data = field.getValue() == null ? null : field.toEntity(MAP_TYPE_REF);
                    if (data == null) {
                        recordResult(batchGrant, repositoryId, List.of(sha), Commit.MetadataState.FAILED);
                        continue;
                    }
                    var actors = new Actors(CommitAuthorEnrichmentService.isWhole(response, i));
                    String alias = "commit" + i;
                    Page authorsPage = Page.read(data.get("authors"), 0, listAnswered(response, alias, "authors"));
                    Page prsPage = Page.read(
                            data.get("associatedPullRequests"),
                            0,
                            listAnswered(response, alias, "associatedPullRequests"));
                    StoredCommit stored = sourceWrites.write(
                            batchGrant, () -> storeCommit(data, sha, repositoryId, actors, authorsPage, prsPage));
                    if (stored == null) continue;
                    enriched++;
                    if (stored.needsFollowUp()) remaining.add(stored);
                } catch (ConnectionEndedException e) {
                    throw e;
                } catch (RuntimeException e) {
                    log.warn(
                            "Failed to store metadata for commit, retrying next run: sha={}, error={}",
                            sha,
                            e.getClass().getSimpleName());
                    recordResult(batchGrant, repositoryId, List.of(sha), Commit.MetadataState.FAILED);
                }
            }
            for (StoredCommit stored : remaining) {
                Commit.MetadataState state;
                try {
                    for (String email : stored.actors().erasedEmails) {
                        if (!removedEmails.contains(email)) {
                            erasedActors.removeEmail(stored.commitId(), email);
                            removedEmails.add(email);
                        }
                    }
                    var authors = fetchRemainingAuthors(batchGrant, owner, repoName, scopeId, stored, nameWithOwner);
                    var prs = fetchRemainingPullRequests(
                            batchGrant, owner, repoName, scopeId, stored, repositoryId, nameWithOwner);
                    state = stored.result(authors, prs);
                } catch (ConnectionEndedException e) {
                    throw e;
                } catch (RuntimeException e) {
                    log.warn(
                            "Failed to store a commit page, retrying next run: sha={}, error={}",
                            stored.sha(),
                            e.getClass().getSimpleName());
                    state = Commit.MetadataState.FAILED;
                }
                // Each page has its own grant. Only a read under one credential proves both lists complete.
                if (batchGrant.equals(sourceWrites.renewed(grant))) {
                    recordResult(batchGrant, repositoryId, List.of(stored.sha()), state);
                }
            }
        }

        log.info("Stored commit metadata: repoId={}, processed={}/{}", repositoryId, enriched, validShas.size());
        return enriched;
    }

    /** A refusal of a sibling field such as statusCheckRollup says nothing about either list. */
    private static boolean listAnswered(ClientGraphQlResponse response, String alias, String field) {
        for (var error : response.getErrors()) {
            List<Object> path = error.getParsedPath();
            if (path.isEmpty()) return false;
            if (!"repository".equals(path.getFirst())) continue;
            if (path.size() == 1) return false;
            if (!alias.equals(path.get(1))) continue;
            if (path.size() == 2 || field.equals(path.get(2))) {
                return false;
            }
        }
        return true;
    }

    private void recordResult(SourceGrant grant, Long repositoryId, List<String> shas, Commit.MetadataState state) {
        sourceWrites.write(grant, () -> {
            commitRepository.recordMetadataState(repositoryId, shas, state);
            return null;
        });
    }

    private @Nullable ClientGraphQlResponse fetchBatch(
            String owner, String repoName, Long scopeId, List<String> batch, String nameWithOwner) {
        String queryString = buildBatchQuery(owner, repoName, batch);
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

                return response;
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

        return null;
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

    /** Store the first page and its result together. An interrupted follow-up leaves the commit selectable. */
    private @Nullable StoredCommit storeCommit(
            Map<String, Object> commitData, String sha, Long repositoryId, Actors actors, Page authors, Page prs) {
        var commitOpt = commitRepository.findByShaAndRepositoryId(sha, repositoryId);
        if (commitOpt.isEmpty()) return null;
        Long commitId = commitOpt.get().getId();
        boolean validAuthors = processAuthors(authors.nodes(), commitId, actors) && authors.valid();
        processCommitter(commitData, commitId, actors);
        boolean validPrs = linkPullRequests(prs.nodes(), commitId, repositoryId) && prs.valid();
        boolean valid = validAuthors && validPrs;
        AuthoredText text = actors.keepStoredText || !validAuthors ? null : AuthoredText.from(commitData);
        AuthoredText pending = null;
        if (authors.next() != null) {
            pending = text;
            text = null;
        } else if (text != null && !erasedActors.holdNoneErased(commitId, actors.subjects)) {
            throw new IllegalStateException("An actor of the commit was erased while its data was stored");
        }
        updateEnrichmentMetadata(commitData, commitId, text);
        if (actors.namesErased()) {
            erasedActors.remove(commitId, actors.authorErased, actors.coAuthorErased, actors.committerErased);
        }
        var stored = new StoredCommit(commitId, sha, actors, pending, authors, prs, valid);
        // An older row can gain an erasure mark on this page. A stop here must still leave its next page due.
        var state = valid ? Commit.MetadataState.COMPLETED : Commit.MetadataState.FAILED;
        commitRepository.recordMetadataState(
                repositoryId, List.of(sha), stored.needsFollowUp() ? Commit.MetadataState.PENDING : state);
        return stored;
    }

    private boolean processAuthors(List<?> nodes, Long commitId, Actors actors) {
        boolean valid = true;
        for (int ordinal = 0; ordinal < nodes.size(); ordinal++) {
            Object nodeObj = nodes.get(ordinal);
            if (!(nodeObj instanceof Map<?, ?> authorNode)) {
                // An author GitHub could not return can be an erased person.
                valid = false;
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

        return valid;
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

    private boolean linkPullRequests(List<?> nodes, Long commitId, Long repositoryId) {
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

        return prNumbers.size() == nodes.size();
    }

    private Commit.MetadataState fetchRemainingAuthors(
            SourceGrant grant,
            String owner,
            String repoName,
            Long scopeId,
            StoredCommit overflow,
            String nameWithOwner) {
        String cursor = overflow.authors().next();
        int totalFetched = overflow.authors().nodes().size();
        int page = 0;
        boolean keepStoredText = false;
        boolean valid = true;

        while (cursor != null && page < MAX_FOLLOW_UP_PAGES) {
            page++;

            if (graphQlClientProvider.isRateLimitCritical(scopeId)) {
                if (!graphQlSyncCoordinator.waitForRateLimitIfNeeded(
                        scopeId, "commit author follow-up", "commit", overflow.sha(), log)) {
                    log.warn(
                            "Aborting author follow-up pagination due to rate limit: sha={}, fetched={}",
                            overflow.sha(),
                            totalFetched);
                    return Commit.MetadataState.FAILED;
                }
            }

            SourceGrant pageGrant = sourceWrites.renewed(grant);
            String query = buildSingleCommitAuthorsQuery(owner, repoName, overflow.sha(), cursor);
            Page authors = executeSingleCommitFollowUp(
                    query,
                    totalFetched,
                    "authors",
                    scopeId,
                    nameWithOwner,
                    "author follow-up for " + overflow.sha().substring(0, 7));

            if (authors.nodes().isEmpty()) return Commit.MetadataState.FAILED;
            valid &= authors.valid();
            List<?> nodes = authors.nodes();

            // Upsert remaining authors with incrementing ordinals
            for (int i = 0; i < nodes.size(); i++) {
                Object nodeObj = nodes.get(i);
                if (!(nodeObj instanceof Map<?, ?> authorNode)) {
                    valid = false;
                    continue;
                }

                String email = normalizeString(authorNode.get("email"));
                String name = normalizeString(authorNode.get("name"));
                Long nativeUserId = extractNativeUserId(authorNode);
                if (erasedActors.erased(
                        overflow.commitId(), nativeUserId, email, authors.valid() && authorNode.get("user") == null)) {
                    keepStoredText = true;
                    sourceWrites.write(pageGrant, () -> {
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

                sourceWrites.write(pageGrant, () -> {
                    contributorRepository.upsertContributorByNativeUserId(
                            overflow.commitId(), nativeUserId, role, name, email, ordinal);
                    return null;
                });
            }

            totalFetched += nodes.size();

            cursor = authors.next();
        }
        if (!valid) return Commit.MetadataState.FAILED;
        if (cursor != null) {
            log.warn("Hit max follow-up pages for commit authors: sha={}, pages={}", overflow.sha(), page);
            return Commit.MetadataState.PAGE_LIMIT;
        }
        // Only a complete author list shows that the withheld text names no erased person.
        AuthoredText text = overflow.pendingText();
        if (!keepStoredText
                && text != null
                && grant.equals(sourceWrites.renewed(grant))
                && !writeAuthoredText(grant, overflow, text)) {
            return Commit.MetadataState.FAILED;
        }
        return Commit.MetadataState.COMPLETED;
    }

    /**
     * Fetches remaining associated pull requests for a single commit whose connection overflowed.
     * Issues cursor-based paginated queries until all PRs are fetched.
     */
    private Commit.MetadataState fetchRemainingPullRequests(
            SourceGrant grant,
            String owner,
            String repoName,
            Long scopeId,
            StoredCommit overflow,
            Long repositoryId,
            String nameWithOwner) {
        String cursor = overflow.pullRequests().next();
        int totalFetched = overflow.pullRequests().nodes().size();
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
                    return Commit.MetadataState.FAILED;
                }
            }

            SourceGrant pageGrant = sourceWrites.renewed(grant);
            String query = buildSingleCommitPrsQuery(owner, repoName, overflow.sha(), cursor);
            Page prs = executeSingleCommitFollowUp(
                    query,
                    totalFetched,
                    "associatedPullRequests",
                    scopeId,
                    nameWithOwner,
                    "PR follow-up for " + overflow.sha().substring(0, 7));

            if (prs.nodes().isEmpty()) return Commit.MetadataState.FAILED;
            if (!sourceWrites.write(
                    pageGrant, () -> linkPullRequests(prs.nodes(), overflow.commitId(), repositoryId))) {
                return Commit.MetadataState.FAILED;
            }
            if (!prs.valid()) return Commit.MetadataState.FAILED;
            totalFetched += prs.nodes().size();
            cursor = prs.next();
        }
        if (cursor != null) {
            log.warn("Hit max follow-up pages for commit PRs: sha={}, pages={}", overflow.sha(), page);
            return Commit.MetadataState.PAGE_LIMIT;
        }
        return Commit.MetadataState.COMPLETED;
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

    private Page executeSingleCommitFollowUp(
            String queryString, int offset, String connection, Long scopeId, String nameWithOwner, String description) {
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

                ClientResponseField field = response.field("repository.object." + connection);
                if (field.getValue() == null) break;
                return Page.read(field.toEntity(MAP_TYPE_REF), offset, listAnswered(response, "object", connection));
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

        return new Page(List.of(), null, false);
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
    private boolean writeAuthoredText(SourceGrant grant, StoredCommit overflow, AuthoredText text) {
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
            return true;
        } catch (ConnectionEndedException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn(
                    "Failed to store commit text after author follow-up, keeping the stored text: sha={}, error={}",
                    overflow.sha(),
                    e.getClass().getSimpleName());
            return false;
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

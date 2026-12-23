package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.platform.cache.SnapshotMemo;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewRepositoryPreparer.PreparedReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.CommitSignature;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The people whose work the commits of a reviewed range hold: each author, committer and co-author, as a user of the
 * repository's provider (ADR 0178 § Update — 2026-12-23). It reads the range from the mirror, because the commits of a
 * branch can reach the database hours after the pull request does.
 *
 * <p>A person is known by a link of the commit itself. Without one, they are known when exactly one user of the provider
 * owns the address. It stores no link: an address is whatever its author typed, and a wrong link is a false claim
 * about a person ({@link CommitAuthorResolver}). No address leaves this class.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ScmRangeAuthors {
    /** The committer of a commit that somebody made on the website of the provider: the server, not a person. */
    private static final Set<String> WEB_COMMITTERS = Set.of("noreply@github.com", "noreply@gitlab.com");

    /** The addresses that coding tools and automations write. A tool has no choice that a review could ignore. */
    private static final Set<String> TOOLS = Set.of(
            "noreply@anthropic.com",
            "noreply@openai.com",
            "codex@openai.com",
            "cursoragent@cursor.com",
            "copilot@github.com",
            "noreply@coderabbit.ai",
            "github-actions@github.com",
            "198982749+copilot@users.noreply.github.com");

    /** The address that GitHub gives to an app. Brackets are reserved for apps: no person can have such a login. */
    private static final Pattern GITHUB_APP =
            Pattern.compile("(?:\\d+\\+)?[a-z0-9-]+\\[bot]@users\\.noreply\\.github\\.com");

    /** GitHub and GitLab read this trailer on any line of the message, in any case. */
    private static final Pattern CO_AUTHOR =
            Pattern.compile("(?im)^[ \\t]*co-authored-by:[^<\\r\\n]*<\\s*([^<>\\s]+)\\s*>");

    private final GitRepositoryManager git;
    private final ScmContributorQueryRepository queries;
    private final CommitAuthorResolver resolver;
    private final IdentityProviderLookup providers;

    /** Each source of a capture asks for the same range. */
    private final SnapshotMemo<PreparedReview, People> known = new SnapshotMemo<>(People.class);

    /**
     * @param userIds the known people of the range
     * @param complete false when the range also names somebody who is not known
     */
    record People(Set<Long> userIds, boolean complete) {
        static final People NONE = new People(Set.of(), true);
    }

    People of(PreparedReview range) {
        return known.get(range, () -> read(range));
    }

    private People read(PreparedReview range) {
        Map<String, Set<String>> named = new LinkedHashMap<>();
        git.forEachCommitSignature(
                range.key(), range.target(), range.head(), commit -> named.put(commit.sha(), addresses(commit)));
        if (named.isEmpty()) return People.NONE;
        long repositoryId = range.key().repositoryId();
        Map<String, Map<String, Set<Long>>> links = new HashMap<>();
        for (var link : queries.commitLinks(repositoryId, named.keySet().toArray(String[]::new)))
            links.computeIfAbsent(link.getSha(), sha -> new HashMap<>())
                    .computeIfAbsent(link.getAddress(), address -> new HashSet<>())
                    .add(link.getUserId());
        Set<Long> people = new HashSet<>();
        Set<String> unlinked = new HashSet<>();
        named.forEach((sha, addresses) -> {
            var own = links.getOrDefault(sha, Map.of());
            for (String address : addresses) {
                var users = own.get(address);
                if (users == null) unlinked.add(address);
                else people.addAll(users);
            }
        });
        boolean complete = unlinked.isEmpty() || resolve(repositoryId, unlinked, people);
        return new People(Set.copyOf(people), complete);
    }

    /** Adds the one owner of each address to {@code people}; false when an address has none, or more than one. */
    private boolean resolve(long repositoryId, Set<String> addresses, Set<Long> people) {
        long providerId = queries.providerOf(repositoryId);
        var type = providers.findById(providerId).orElseThrow().type();
        Map<String, Set<Long>> owners = new HashMap<>();
        for (var owner : queries.addressOwners(providerId, addresses.toArray(String[]::new)))
            owners.computeIfAbsent(owner.getAddress(), address -> new HashSet<>())
                    .add(owner.getUserId());
        boolean complete = true;
        for (String address : addresses) {
            if (address.isEmpty()) {
                complete = false;
                continue;
            }
            var users = owners.getOrDefault(address, Set.of());
            // GitHub writes the account id into its private addresses, so such an address needs no earlier commit.
            Long user = users.isEmpty()
                    ? resolver.resolveByEmail(address, providerId, type)
                    : users.size() == 1 ? users.iterator().next() : null;
            if (user == null) complete = false;
            else people.add(user);
        }
        return complete;
    }

    /** The addresses of the people that a commit names, in lower case. One without an address names nobody: "". */
    private static Set<String> addresses(CommitSignature commit) {
        Set<String> addresses = new HashSet<>();
        addresses.add(normalized(commit.authorEmail()));
        String committer = normalized(commit.committerEmail());
        if (!WEB_COMMITTERS.contains(committer)) addresses.add(committer);
        var trailer = CO_AUTHOR.matcher(commit.message());
        while (trailer.find()) {
            String coAuthor = normalized(Objects.requireNonNull(trailer.group(1)));
            if (coAuthor.contains("@")) addresses.add(coAuthor);
        }
        addresses.removeIf(address ->
                TOOLS.contains(address) || GITHUB_APP.matcher(address).matches());
        return addresses;
    }

    private static String normalized(String address) {
        return address.strip().toLowerCase(Locale.ROOT);
    }
}

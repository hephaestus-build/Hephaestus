package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.platform.cache.SnapshotMemo;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewRepositoryPreparer.PreparedReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAddressRules;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.CommitSignature;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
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
    /**
     * The addresses that coding tools of no provider write. A tool has no choice that a review could ignore. The tools of
     * a provider are in its {@link CommitAddressRules}.
     */
    private static final Set<String> TOOLS = Set.of(
            "noreply@anthropic.com",
            "noreply@openai.com",
            "codex@openai.com",
            "cursoragent@cursor.com",
            "noreply@coderabbit.ai");

    /** GitHub and GitLab read this trailer on any line of the message, in any case. */
    private static final Pattern CO_AUTHOR =
            Pattern.compile("(?im)^[ \\t]*co-authored-by:[^<\\r\\n]*<\\s*([^<>\\s]+)\\s*>");

    private final GitRepositoryManager git;
    private final ScmContributorQueryRepository queries;
    private final CommitAuthorResolver resolver;
    private final IdentityProviderLookup providers;
    private final List<CommitAddressRules> rules;

    /** Each source of a capture asks for the same range. */
    private final SnapshotMemo<PreparedReview, People> known = new SnapshotMemo<>(People.class);

    /**
     * @param userIds the known people of the range
     * @param onlyCommitted those of them who are neither author nor co-author of a commit
     * @param complete false when the range also names somebody who is not known
     */
    record People(Set<Long> userIds, Set<Long> onlyCommitted, boolean complete) {
        static final People NONE = new People(Set.of(), Set.of(), true);
    }

    People of(PreparedReview range) {
        return known.get(range, () -> read(range));
    }

    private People read(PreparedReview range) {
        Map<String, Map<String, Boolean>> named = new LinkedHashMap<>();
        git.forEachCommitSignature(
                range.key(), range.target(), range.head(), commit -> named.put(commit.sha(), addresses(commit)));
        if (named.isEmpty()) return People.NONE;
        long repositoryId = range.key().repositoryId();
        Map<String, Map<String, Set<Long>>> links = new HashMap<>();
        for (var link : queries.commitLinks(repositoryId, named.keySet().toArray(String[]::new)))
            links.computeIfAbsent(link.getSha(), sha -> new HashMap<>())
                    .computeIfAbsent(link.getAddress(), address -> new HashSet<>())
                    .add(link.getUserId());
        // Each with whether they wrote a commit.
        Map<Long, Boolean> people = new HashMap<>();
        Map<String, Boolean> unlinked = new HashMap<>();
        named.forEach((sha, addresses) -> {
            var own = links.getOrDefault(sha, Map.of());
            addresses.forEach((address, wrote) -> {
                var users = own.get(address);
                if (users == null) unlinked.merge(address, wrote, Boolean::logicalOr);
                else users.forEach(user -> people.merge(user, wrote, Boolean::logicalOr));
            });
        });
        boolean complete = unlinked.isEmpty() || resolve(repositoryId, unlinked, people);
        var onlyCommitted = people.entrySet().stream()
                .filter(person -> !person.getValue())
                .map(Map.Entry::getKey)
                .collect(Collectors.toUnmodifiableSet());
        return new People(Set.copyOf(people.keySet()), onlyCommitted, complete);
    }

    /** Adds the one owner of each address to {@code people}; false when an address has none, or more than one. */
    private boolean resolve(long repositoryId, Map<String, Boolean> addresses, Map<Long, Boolean> people) {
        long providerId = queries.providerOf(repositoryId);
        var type = providers.findById(providerId).orElseThrow().type();
        Map<String, Set<Long>> owners = new HashMap<>();
        for (var owner : queries.addressOwners(providerId, addresses.keySet().toArray(String[]::new)))
            owners.computeIfAbsent(owner.getAddress(), address -> new HashSet<>())
                    .add(owner.getUserId());
        boolean complete = true;
        for (var named : addresses.entrySet()) {
            String address = named.getKey();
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
            else people.merge(user, named.getValue(), Boolean::logicalOr);
        }
        return complete;
    }

    /**
     * The addresses of the people that a commit names, in lower case, each with whether that person wrote it. One without
     * an address names nobody: "".
     */
    private Map<String, Boolean> addresses(CommitSignature commit) {
        Map<String, Boolean> addresses = new HashMap<>();
        String committer = normalized(commit.committerEmail());
        String author = normalized(commit.authorEmail());
        // The change that a tool made is the change of the person who committed it.
        if (rules.stream().noneMatch(rule -> rule.isWebCommitter(committer))) addresses.put(committer, isTool(author));
        addresses.put(author, true);
        var trailer = CO_AUTHOR.matcher(commit.message());
        while (trailer.find()) {
            String coAuthor = normalized(Objects.requireNonNull(trailer.group(1)));
            if (coAuthor.contains("@")) addresses.put(coAuthor, true);
        }
        addresses.keySet().removeIf(this::isTool);
        return addresses;
    }

    private boolean isTool(String address) {
        return TOOLS.contains(address) || rules.stream().anyMatch(rule -> rule.isTool(address));
    }

    private static String normalized(String address) {
        return address.strip().toLowerCase(Locale.ROOT);
    }
}

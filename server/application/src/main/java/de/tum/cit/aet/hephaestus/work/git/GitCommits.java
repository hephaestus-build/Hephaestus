package de.tum.cit.aet.hephaestus.work.git;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.ItemMembers;
import de.tum.cit.aet.hephaestus.work.ItemMembers.Member;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.GitOperationException;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import java.io.Serial;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;

/** The comparison fixes membership. A force push can leave unrelated commits linked to the same change. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitCommits {
    private final GitRepositoryManager git;
    private final JdbcClient jdbc;

    public record Range(RepositoryKey key, @Nullable String base, String head) {}

    private record Authors(PersonIdentity primary, Set<PersonIdentity> all) {}

    private Map<String, Authors> authors(RepositoryKey key, List<CommitDetails> commits) {
        var authors = new HashMap<String, Authors>();
        var contributors = new HashMap<String, Set<PersonIdentity>>();
        var erased = new HashSet<String>();
        jdbc.sql("""
                SELECT c.sha, c.authored_text_erased OR c.author_erased OR
                      public.person_identity_erased(u.provider_id,CAST(u.native_id AS text),'') AS erased,
                      u.provider_id,u.native_id,u.id=c.author_id AS primary_author
                FROM public.git_commit c
                JOIN LATERAL (
                    SELECT c.author_id AS user_id UNION
                    SELECT other.user_id FROM public.commit_contributor other WHERE other.commit_id=c.id
                ) people ON true
                JOIN public."user" u ON u.id=people.user_id
                WHERE c.repository_id=? AND c.sha=ANY(?)
                """)
                .params(
                        key.repositoryId(),
                        new SqlArrayValue(
                                "text", commits.stream().map(CommitDetails::sha).toArray()))
                .query((row, index) -> {
                    String sha = row.getString("sha");
                    if (row.getBoolean("erased")) erased.add(sha);
                    else {
                        var writer = new PersonIdentity(row.getLong("provider_id"), row.getString("native_id"), null);
                        var people = contributors.computeIfAbsent(sha, ignored -> new HashSet<>());
                        people.add(writer);
                        if (row.getBoolean("primary_author")) authors.put(sha, new Authors(writer, people));
                    }
                    return sha;
                })
                .list();
        erased.forEach(authors::remove);
        return authors;
    }

    private ItemMembers read(Range range) {
        String base = range.base();
        if (base == null || !ObjectId.isId(base) || !ObjectId.isId(range.head()) || !git.isEnabled())
            return new ItemMembers(List.of(), Optional.of(Gap.UNAVAILABLE));
        var details = new ArrayList<CommitDetails>();
        try {
            git.forEachCommitBetween(range.key(), base, range.head(), commit -> {
                if (details.size() >= 1000) throw new RangeTooLarge();
                details.add(commit);
            });
        } catch (RangeTooLarge large) {
            return new ItemMembers(List.of(), Optional.of(Gap.TOO_LARGE));
        } catch (GitOperationException | IllegalStateException missing) {
            return new ItemMembers(List.of(), Optional.of(Gap.UNAVAILABLE));
        }
        var writers = authors(range.key(), details);
        var members = new ArrayList<Member>();
        boolean incomplete = false;
        for (var commit : details.reversed()) {
            var people = writers.get(commit.sha());
            if (people == null || commit.changedFiles() != commit.fileChanges().size()) {
                incomplete = true;
                continue;
            }
            members.add(member(commit, people.primary(), people.all()));
        }
        return new ItemMembers(members, incomplete ? Optional.of(Gap.INCOMPLETE) : Optional.empty());
    }

    private static final class RangeTooLarge extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;
    }

    static Member member(CommitDetails commit, PersonIdentity author, Set<PersonIdentity> writers) {
        var fields = new ArrayList<ItemContent.Part>();
        Member.field(fields, "sha", commit.sha());
        Member.field(fields, "message", commit.rawMessage());
        Member.field(fields, "parentCount", commit.parentShas().size());
        Member.field(fields, "authoredAt", commit.authoredAt());
        int index = 0;
        for (var file : commit.fileChanges()) {
            String prefix = "file:" + index++ + ":";
            Member.field(fields, prefix + "path", file.filename());
            Member.field(fields, prefix + "previousPath", file.previousFilename());
            Member.field(fields, prefix + "additions", file.additions());
            Member.field(fields, prefix + "deletions", file.deletions());
        }
        return new Member(commit.sha(), fields, writers).authored(author, commit.authoredAt());
    }

    public Answer open(Range range, Address address) {
        var members = read(range);
        if (members.members().isEmpty() && members.gap().isPresent())
            return members.gap().orElseThrow();
        return members.open(address, Optional.of(range.head()));
    }

    public Candidates search(Range range, Search search) {
        return read(range).search(search, Optional.of(range.head()));
    }
}

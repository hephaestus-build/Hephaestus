package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemMembers;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemMembers.Member;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitDetails;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.CommitMessages;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitCommitAuthors;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager.GitOperationException;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.RepositoryKey;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.io.Serial;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The comparison fixes membership. A force push can leave unrelated commits linked to the same change. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitCommits {
    private final GitRepositoryManager git;
    private final GitCommitAuthors contributors;

    public record Range(RepositoryKey key, @Nullable String base, String head) {}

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
        var writers = contributors.authors(range.key(), details);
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
        Member.field(fields, "message", CommitMessages.withoutTrailerAddresses(commit.rawMessage()));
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

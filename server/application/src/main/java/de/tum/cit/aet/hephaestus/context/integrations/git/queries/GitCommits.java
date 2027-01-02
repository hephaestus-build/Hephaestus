package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartList;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.GitOperationException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitDetails;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.io.Serial;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The comparison fixes membership. A force push can leave unrelated commits linked to the same change.
 * Only a confirmed no-account answer permits a commit without a byline. An unknown author or missing time
 * leaves the list incomplete. Linked co-authors and committers remain writers in either case.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitCommits {
    private final GitRepositoryManager git;
    private final GitCommitAuthors contributors;

    public record Range(RepositoryKey key, @Nullable String base, String head) {}

    private PartList read(Range range) {
        String base = range.base();
        if (base == null || !ObjectId.isId(base) || !ObjectId.isId(range.head()) || !git.isEnabled())
            return new PartList(List.of(), Optional.of(Gap.UNAVAILABLE));
        var details = new ArrayList<CommitDetails>();
        try {
            git.forEachCommitBetween(range.key(), base, range.head(), commit -> {
                if (details.size() >= 1000) throw new RangeTooLarge();
                details.add(commit);
            });
        } catch (RangeTooLarge large) {
            return new PartList(List.of(), Optional.of(Gap.TOO_LARGE));
        } catch (GitOperationException | IllegalStateException missing) {
            return new PartList(List.of(), Optional.of(Gap.UNAVAILABLE));
        }
        var writers = contributors.authors(range.key(), details);
        var members = new ArrayList<ItemContent.Part>();
        var others = new HashMap<String, Set<PersonIdentity>>();
        boolean incomplete = false;
        for (var commit : details.reversed()) {
            var people = writers.get(commit.sha());
            if (people == null
                    || commit.authoredAt() == null
                    || commit.changedFiles() != commit.fileChanges().size()) {
                incomplete = true;
                continue;
            }
            members.add(part(commit, range.head(), people.primary()));
            others.put(commit.sha(), people.all());
        }
        return new PartList(members, others, incomplete ? Optional.of(Gap.INCOMPLETE) : Optional.empty());
    }

    private static final class RangeTooLarge extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;
    }

    /** One commit: its message as the words, and the files that it changed as a field. */
    static ItemContent.Part part(CommitDetails commit, String version, @Nullable PersonIdentity author) {
        var fields = new HashMap<String, String>();
        fields.put("parentCount", Integer.toString(commit.parentShas().size()));
        if (!commit.parentShas().isEmpty())
            fields.put("firstParent", commit.parentShas().getFirst());
        var files = new StringBuilder();
        for (var file : commit.fileChanges()) {
            if (!files.isEmpty()) files.append('\n');
            files.append(file.filename())
                    .append(" +")
                    .append(file.additions())
                    .append(" -")
                    .append(file.deletions());
            if (file.previousFilename() != null) files.append(" from ").append(file.previousFilename());
        }
        if (!files.isEmpty()) fields.put("files", files.toString());
        var part = new ItemContent.Part(
                        PartType.COMMIT,
                        commit.sha(),
                        version,
                        ItemContent.Format.TEXT,
                        CommitMessages.withoutTrailerAddresses(commit.rawMessage()))
                .fields(fields);
        return author == null ? part : part.by(author, null, commit.authoredAt());
    }

    public Answer open(Range range, Address address) {
        var commits = read(range);
        if (commits.parts().isEmpty() && commits.gap().isPresent())
            return commits.gap().orElseThrow();
        return commits.open(address, Optional.of(range.head()));
    }

    public Candidates search(Range range, Search search) {
        return read(range).search(search, Optional.of(range.head()));
    }
}

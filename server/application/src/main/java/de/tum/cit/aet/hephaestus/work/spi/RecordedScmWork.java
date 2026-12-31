package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Whose SCM work an answer could read: asked when the answer reads the work, and when a person is erased. */
public interface RecordedScmWork {
    /**
     * The users who have a role on each of these issues and pull requests now, by the id of the item. An item without one
     * is absent. A deleted comment leaves no trace of its author, so a reader asks when it reads the item.
     */
    Map<Long, Set<Long>> peopleOn(Collection<Long> itemIds);

    /**
     * The pull requests among these with a commit that a person wrote whom no link names, so {@link #peopleOn} does not
     * name everyone. A later sync can link that person, or never does. An id that names no stored item counts too.
     */
    Set<Long> withUnlinkedAuthors(Collection<Long> itemIds);

    /** The repositories among these with such a commit, and the ids that name no stored repository. */
    Set<Long> repositoriesWithUnlinkedAuthors(Collection<Long> repositoryIds);

    /** All workspaces with an issue or pull request of this person, including removed items. */
    Set<Long> workspacesOf(PersonScope person);

    /**
     * When Hephaestus stored the first item of this workspace that shows work of the person: an issue or a pull request
     * that is theirs or has them as an assignee or a requested reviewer, or a repository with a commit of theirs.
     */
    Optional<Instant> firstStored(long workspaceId, PersonScope person);

    /** Repositories with a commit the person authored, committed or contributed to. An issue role alone does not count. */
    Set<Long> commitRepositoriesOf(PersonScope person);

    /** The repositories with a commit of the person, or with an issue or a pull request that the person has a role on. */
    Set<Long> repositoriesOf(PersonScope person);
}

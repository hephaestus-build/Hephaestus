package de.tum.cit.aet.hephaestus.context.integrations.git.commit;

import org.jspecify.annotations.Nullable;

/** Marks to set with the first write, before the commit can acquire files or contributors. */
interface CommitAdmission {
    record Marks(boolean author, boolean committer, boolean coAuthor) {}

    Marks marks(
            long repositoryId,
            @Nullable String author,
            @Nullable String committer,
            @Nullable String subject,
            @Nullable String body);
}

package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkChangesDTO;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The diff of a change and the lines that support a review. */
public interface ReviewedDiff {
    /** One commit as Git holds it. Its author fields stay in the mirror: the tool's account names the author. */
    record CommitLine(String sha, String title, Instant authoredAt) {}

    /**
     * What the mirror holds between the target and the head.
     *
     * @param commits the newest {@link #COMMITS} of the range, oldest first
     * @param totalCommits every commit of the range, or null beyond {@link #COUNTED_COMMITS}
     */
    record Current(
            @Nullable WorkChangesDTO changes,
            List<CommitLine> commits,
            @Nullable Integer totalCommits) {}

    int COMMITS = 100;
    int COUNTED_COMMITS = 1000;

    record Location(
            String path,
            CitationSide side,
            int first,
            int last,
            EvidencePiece.@Nullable Turn comment,
            @Nullable String suggestion,
            @Nullable String revision) {
        public boolean matches(String base, String head) {
            return (side == CitationSide.OLD ? base : head).equals(revision);
        }
    }

    boolean isEnabled();

    @Nullable
    Current current(
            ItemRef item,
            long accountId,
            ProviderReference.Visible work,
            long repositoryId,
            @Nullable String target,
            String head);

    EvidencePiece open(
            RepositoryKey key,
            ProviderReference source,
            EvidenceReader.Request request,
            EvidenceReader.Citation citation,
            Location location);
}

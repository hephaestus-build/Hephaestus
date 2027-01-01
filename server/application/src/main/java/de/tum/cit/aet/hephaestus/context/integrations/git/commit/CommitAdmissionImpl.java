package de.tum.cit.aet.hephaestus.context.integrations.git.commit;

import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CoAuthor;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

@RequiredArgsConstructor
class CommitAdmissionImpl implements CommitAdmission {
    private final CommitErasureRepository repositories;
    private final CommitPersonAddresses addresses;

    @Override
    public Marks marks(
            long repositoryId,
            @Nullable String author,
            @Nullable String committer,
            @Nullable String subject,
            @Nullable String body) {
        long server = repositories.serverOf(repositoryId);
        boolean erasedAuthor = erased(server, author);
        boolean erasedCommitter = Objects.equals(author, committer) ? erasedAuthor : erased(server, committer);
        return new Marks(
                erasedAuthor,
                erasedCommitter,
                !erasedAuthor && (namesErasedCoAuthor(server, subject) || namesErasedCoAuthor(server, body)));
    }

    private boolean erased(long server, @Nullable String address) {
        return address != null && !address.isBlank() && addresses.erased(server, address.strip());
    }

    private boolean namesErasedCoAuthor(long server, @Nullable String text) {
        return CoAuthor.from(text, null).stream().anyMatch(actor -> erased(server, actor.email()));
    }
}

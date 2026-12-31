package de.tum.cit.aet.hephaestus.work.docs.item;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Provider-owned document records with exact native identities and account attribution. */
public interface DocumentProjection {
    /** Only documents that this person may read in the current selection. */
    List<ProjectedDocument> documentsForWorkspace(long workspaceId, long readerAccountId);

    List<ProjectedDocument> searchDocuments(long workspaceId, long readerAccountId, String queryText, int limit);

    Set<Long> readableIds(long workspaceId, long readerAccountId, Collection<Long> documentIds);

    /**
     * The agent-facing view of one mirrored document. {@code bodyMarkdown} is {@code null} when the
     * document was removed upstream or its body was evicted under the size cap.
     *
     * <p>{@code createdByName}/{@code updatedByName} are untrusted third-party text and must ride inside
     * quarantined content, never as trusted metadata. {@code *AccountId} resolves lazily through the
     * linked-account chain and is {@code null} until the author links an identity. {@code collaborators}
     * covers editors the creator/last-editor pair misses; a name is known only when that collaborator is
     * also creator or last editor.
     *
     * <p>{@code archived} is Outline's recoverable "archived in the wiki" state, distinct from
     * {@code deleted}: an archived document keeps its body. {@code collectionName} is the display name;
     * {@code collectionSlug} is the stable identity. {@code url} is the link of the document on its server, when
     * the connection names the server and the document is not deleted. {@code mirrorId} is the mirror row's id
     * ({@code outline.document.id}), which a conversation's basis names as the document's source.
     */
    record ProjectedDocument(
            String collectionSlug,
            String slug,
            String title,
            @Nullable String bodyMarkdown,
            boolean deleted,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            @Nullable String createdByName,
            @Nullable String createdBySubject,
            @Nullable Long createdByAccountId,
            @Nullable String updatedByName,
            @Nullable String updatedBySubject,
            @Nullable Long updatedByAccountId,
            List<Collaborator> collaborators,
            boolean archived,
            @Nullable String collectionName,
            @Nullable Instant syncedAt,
            @Nullable String sourceId,
            @Nullable String url,
            @Nullable OutlineSource outlineSource,
            long mirrorId) {
        public ProjectedDocument {
            collaborators = List.copyOf(collaborators);
        }
        /** The persisted provider origin and team key of the source connection. */
        public record OutlineSource(String origin, String team) {}
        /** One document editor: provider-native subject, display name if known, resolved account id if linked. */
        public record Collaborator(
                String subject,
                @Nullable String name,
                @Nullable Long accountId) {}
    }
}

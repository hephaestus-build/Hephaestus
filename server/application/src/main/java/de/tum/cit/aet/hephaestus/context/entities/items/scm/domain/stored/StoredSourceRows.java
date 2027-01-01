package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored;

import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Each tool has one such repository for its own rows. */
@NoRepositoryBean
@WorkspaceAgnostic("The stored rows of a tool have no workspace. The caller found their ids through its own items")
@Transactional(readOnly = true)
public interface StoredSourceRows extends Repository<Item, Long> {
    List<Row> findSources(Collection<Long> ids);

    /** The columns by which the query of a tool answers a {@link StoredSource}. */
    interface Row {
        long getId();

        String getKind();

        long getRepositoryId();

        @Nullable
        Long getChangeId();

        int getNumber();

        @Nullable
        String getTitle();

        @Nullable
        String getUrl();

        boolean getDraft();

        boolean getDeleted();

        boolean getHidden();

        boolean getErased();

        @Nullable
        Instant getCreatedAt();

        @Nullable
        Instant getUpdatedAt();

        @Nullable
        Instant getMergedAt();

        @Nullable
        String getRevision();

        default StoredSource source() {
            return new StoredSource(
                    getId(),
                    new ItemKind(getKind()),
                    getRepositoryId(),
                    getChangeId(),
                    getNumber(),
                    getTitle(),
                    getUrl(),
                    getDraft(),
                    getDeleted(),
                    getHidden(),
                    getErased(),
                    getCreatedAt(),
                    getUpdatedAt(),
                    getMergedAt(),
                    getRevision());
        }
    }
}

package de.tum.cit.aet.hephaestus.work.scm.domain.commit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Immutable;

/**
 * What commits belong to, in both tools. The database writes and deletes the row together with the repository or the
 * project that a tool stores under the same id.
 */
@Entity
@Immutable
@Getter
@Table(
        name = "git_repository",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uq_git_repository",
                    columnNames = {"provider_id", "native_id"}),
            @UniqueConstraint(
                    name = "uq_git_repository_identity",
                    columnNames = {"id", "provider_id", "native_id"})
        })
public class GitRepository {
    @Id
    @ColumnDefault("nextval('public.tool_row_id_seq')")
    private Long id;

    @Column(name = "provider_id", nullable = false)
    private Long providerId;

    @Column(name = "native_id", nullable = false)
    private Long nativeId;
}

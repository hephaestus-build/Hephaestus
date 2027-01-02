package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common;

import jakarta.persistence.Column;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.Hibernate;
import org.jspecify.annotations.Nullable;

/** A row of a GitHub table that has an id of its own. GitHub's id of the thing is a column of each table. */
@MappedSuperclass
@Getter
@Setter
@NoArgsConstructor
@ToString
public abstract class GitHubEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    protected Long id;

    protected @Nullable Instant createdAt;

    protected @Nullable Instant updatedAt;

    @Column(name = "server_id", nullable = false)
    protected Long serverId;

    // Rows of two tables are never equal, also when one is a Hibernate proxy.
    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof GitHubEntity that)) return false;
        return id != null && id.equals(that.getId()) && Hibernate.getClassLazy(this) == Hibernate.getClassLazy(that);
    }

    @Override
    public int hashCode() {
        return Hibernate.getClassLazy(this).hashCode();
    }
}

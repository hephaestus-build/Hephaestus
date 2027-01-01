package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** An item that GitLab deleted. A late delivery or an old page of a list must not store it again. */
@Entity
@Table(schema = "gitlab", name = "deleted_item")
@IdClass(GitLabDeletedItem.Key.class)
@Getter
@NoArgsConstructor
public class GitLabDeletedItem {

    @Id
    private long projectId;

    @Id
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private Kind kind;

    @Id
    private long nativeId;

    public GitLabDeletedItem(long projectId, Kind kind, long nativeId) {
        this.projectId = projectId;
        this.kind = kind;
        this.nativeId = nativeId;
    }

    public enum Kind {
        ISSUE,
        MERGE_REQUEST,
        NOTE,
    }

    public record Key(long projectId, Kind kind, long nativeId) implements Serializable {}
}

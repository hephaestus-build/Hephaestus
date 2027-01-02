package de.tum.cit.aet.hephaestus.reviews.requests;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

@Entity
@Table(
        name = "review_scope_repository",
        indexes = @Index(name = "idx_review_scope_repository_workspace", columnList = "workspace_id,item_id"))
@IdClass(ReviewScopeRepository.Key.class)
@Getter
@Setter
@NoArgsConstructor
public class ReviewScopeRepository {

    @Id
    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    @Id
    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "base_branches", nullable = false, columnDefinition = "text[]")
    private String[] baseBranches = new String[0];

    public List<String> getBaseBranches() {
        return List.of(baseBranches);
    }

    public void setBaseBranches(List<String> baseBranches) {
        this.baseBranches = baseBranches.toArray(String[]::new);
    }

    public ReviewScopeRepository(Long workspaceId, Long itemId, List<String> baseBranches) {
        this.workspaceId = workspaceId;
        this.itemId = itemId;
        this.baseBranches = baseBranches.toArray(String[]::new);
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Nullable
        private Long workspaceId;

        @Nullable
        private Long itemId;
    }
}

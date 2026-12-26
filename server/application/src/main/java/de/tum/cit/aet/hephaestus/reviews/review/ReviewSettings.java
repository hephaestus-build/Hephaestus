package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.workspaces.settings.WorkspaceReviewScope;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;

@Entity
@Table(name = "review_settings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReviewSettings {
    @Id
    @Column(name = "workspace_id")
    private Long workspaceId;

    @Column(nullable = false)
    private long version;

    @Enumerated(EnumType.STRING)
    @ColumnDefault("'ALL'")
    @Column(name = "review_scope_repositories", nullable = false, length = 24)
    private ReviewScopeMode repositories = ReviewScopeMode.ALL;

    @Enumerated(EnumType.STRING)
    @ColumnDefault("'ALL'")
    @Column(name = "review_scope_people", nullable = false, length = 24)
    private ReviewScopeMode people = ReviewScopeMode.ALL;

    ReviewSettings(long workspaceId) {
        this.workspaceId = workspaceId;
    }

    /** The tag covers selections and generated paths too. Their rows can change while both modes stay the same. */
    void recordChange(WorkspaceReviewScope scope) {
        repositories = scope.repositoryMode();
        people = scope.personMode();
        version++;
    }
}

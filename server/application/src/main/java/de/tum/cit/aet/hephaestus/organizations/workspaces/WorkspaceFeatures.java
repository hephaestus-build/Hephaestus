package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.UpdateWorkspaceFeaturesRequestDTO;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;

/**
 * What a workspace turns on. Practice reviews default to {@code false} (a new workspace opts in once its
 * practices and model are ready); their triggers default to {@code true}, so turning reviews on activates
 * both. Reviews of boards (ADR 0165) default to {@code false}. Every {@code @ColumnDefault} mirrors the
 * Liquibase default so Hibernate's hbm2ddl validation does not drift from the migration.
 *
 * @see UpdateWorkspaceFeaturesRequestDTO
 */
@Embeddable
@Getter
@Setter
public class WorkspaceFeatures {

    @NotNull
    @ColumnDefault("false")
    @Column(name = "practices_enabled", nullable = false)
    private Boolean practicesEnabled = false;

    @NotNull
    @ColumnDefault("true")
    @Column(name = "practice_review_event_enabled", nullable = false)
    private Boolean practiceReviewEventEnabled = true;

    @NotNull
    @ColumnDefault("true")
    @Column(name = "practice_review_request_enabled", nullable = false)
    private Boolean practiceReviewRequestEnabled = true;

    @NotNull
    @ColumnDefault("false")
    @Column(name = "board_reviews_enabled", nullable = false)
    private Boolean boardReviewsEnabled = false;

    /** PATCH semantics: null fields are ignored, non-null fields overwrite. */
    public void applyPatch(UpdateWorkspaceFeaturesRequestDTO request) {
        if (request.practicesEnabled() != null) this.practicesEnabled = request.practicesEnabled();
        if (request.practiceReviewEventEnabled() != null) {
            this.practiceReviewEventEnabled = request.practiceReviewEventEnabled();
        }
        if (request.practiceReviewRequestEnabled() != null) {
            this.practiceReviewRequestEnabled = request.practiceReviewRequestEnabled();
        }
        if (request.boardReviewsEnabled() != null) this.boardReviewsEnabled = request.boardReviewsEnabled();
    }
}

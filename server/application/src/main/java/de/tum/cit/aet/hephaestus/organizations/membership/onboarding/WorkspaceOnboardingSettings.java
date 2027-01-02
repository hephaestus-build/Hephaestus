package de.tum.cit.aet.hephaestus.organizations.membership.onboarding;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;

/** Optional first-visit setup; it never creates or revokes membership. */
@Entity
@Table(name = "workspace_onboarding_settings")
@Getter
@Setter
class WorkspaceOnboardingSettings {
    @Id
    @Column(name = "workspace_id")
    private Long workspaceId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "workspace_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_onboarding_settings_workspace"))
    private Workspace workspace;

    @ColumnDefault("false")
    @Column(nullable = false)
    private boolean enabled = false;

    /** Counts the changes of what setup asks, so that a member who skipped it sees it again. */
    @ColumnDefault("0")
    @Column(nullable = false)
    private long revision = 0;
}

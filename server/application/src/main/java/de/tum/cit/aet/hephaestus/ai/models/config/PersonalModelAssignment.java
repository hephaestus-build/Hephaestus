package de.tum.cit.aet.hephaestus.ai.models.config;

import de.tum.cit.aet.hephaestus.ai.models.LlmModel;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * The model that the organization chooses for personal conversations of one data-handling tier: conversations of an account with no
 * workspace, paid from the instance's personal purse. At most one row for each of {@code IN_HOUSE} and {@code CLOUD};
 * no row leaves that tier unconfigured. {@code UNDECLARED} is never a personal tier.
 */
@Entity
@IdClass(PersonalModelAssignment.Key.class)
@Table(
        name = "personal_model_assignment",
        indexes = @Index(name = "idx_personal_model_assignment_model", columnList = "llm_model_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PersonalModelAssignment {

    public record Key(long organizationId, DataHandlingTier tier) {
        static Key current(DataHandlingTier tier) {
            return new Key(OrganizationContext.current().orElseThrow().id(), tier);
        }
    }

    @Id
    @Column(name = "organization_id", nullable = false, updatable = false)
    private long organizationId;

    @Id
    @Enumerated(EnumType.STRING)
    @Column(name = "tier", nullable = false, length = 16, updatable = false)
    private DataHandlingTier tier;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "llm_model_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_personal_model_assignment_model"))
    @ToString.Exclude
    private LlmModel model;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;

    public PersonalModelAssignment(DataHandlingTier tier, LlmModel model, Instant now) {
        if (tier == DataHandlingTier.UNDECLARED) {
            throw new IllegalArgumentException("A personal conversation never runs on an undeclared model");
        }
        this.organizationId = Key.current(tier).organizationId();
        this.tier = tier;
        this.model = model;
        this.changedAt = now;
    }

    void reassign(LlmModel model, Instant now) {
        this.model = model;
        this.changedAt = now;
    }
}

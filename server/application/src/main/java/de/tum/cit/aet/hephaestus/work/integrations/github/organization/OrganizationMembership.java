package de.tum.cit.aet.hephaestus.work.integrations.github.organization;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

@Entity
@Table(name = "organization_membership")
@IdClass(OrganizationMembershipId.class)
@Getter
@Setter
public class OrganizationMembership {

    @Id
    @Column(name = "organization_id")
    private Long organizationId;

    @Id
    @Column(name = "user_id")
    private Long userId;

    /**
     * The user's role in the organization (provider-agnostic).
     *
     * @see OrganizationMemberRole
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "role", length = 32, nullable = false)
    private OrganizationMemberRole role;

    @Nullable
    private String nativeRole;

    @Nullable
    private String membershipOrigin;

    /** The provider's id of the GitLab group that grants the membership; null where no single group was named. */
    @Nullable
    private Long grantedByGroupId;

    @Nullable
    private Instant expiresAt;
}

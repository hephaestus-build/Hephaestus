package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

@Entity
@Table(name = "organization_member", schema = "github")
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

    /** Empty while GitHub did not name the role: it shows only the public members, without one, to some tokens. */
    @Enumerated(EnumType.STRING)
    @Column(name = "role", length = 32)
    private @Nullable OrganizationMemberRole role;
}

package de.tum.cit.aet.hephaestus.organizations.workspaces;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** The slugs that an organization may not use again. Database triggers reserve slugs, including writes outside the service. */
@Entity
@Table(name = "workspace_slug_reservation")
@Getter
@NoArgsConstructor
public class WorkspaceSlugReservation {
    @EmbeddedId
    private Key id;

    @Embeddable
    public record Key(
            @Column(nullable = false) long organizationId,
            @Column(length = 64, nullable = false) String slug) {}
}

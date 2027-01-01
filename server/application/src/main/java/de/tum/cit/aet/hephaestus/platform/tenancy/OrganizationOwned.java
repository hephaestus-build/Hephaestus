package de.tum.cit.aet.hephaestus.platform.tenancy;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import lombok.Getter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/** The transaction supplies the owner for both JPA and SQL inserts. An unbound insert must fail. */
@MappedSuperclass
@Getter
public abstract class OrganizationOwned {
    @Generated(event = EventType.INSERT)
    @ColumnDefault("(NULLIF(current_setting('hephaestus.organization_id'::text, true), ''::text))::bigint")
    @Column(name = "organization_id", nullable = false, insertable = false, updatable = false)
    private long organizationId;
}

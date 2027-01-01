package de.tum.cit.aet.hephaestus.operations.installation.settings;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/** Whether the organization publishes its statistics. */
@Entity
@Table(name = "public_usage_policy")
@Getter
@Setter
@NoArgsConstructor
public class PublicUsageChoice {

    @Id
    @Column(name = "organization_id", updatable = false)
    private Long organizationId;

    /** Whether the public usage page answers. Null: the configured default decides. */
    @Column(name = "public_usage_allowed")
    private @Nullable Boolean publicUsageAllowed;

    @Version
    @Column(name = "version", nullable = false)
    @ColumnDefault("0")
    private long version;
}

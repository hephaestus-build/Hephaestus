package de.tum.cit.aet.hephaestus.operations.settings;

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

/**
 * What an instance admin decided about the public usage page: its switch. One row for the instance (id =
 * {@link #SINGLETON_ID}), in no workspace.
 */
@Entity
@Table(name = "public_usage_policy")
@Getter
@Setter
@NoArgsConstructor
public class PublicUsageChoice {

    public static final long SINGLETON_ID = 1L;

    @Id
    private Long id;

    /** Whether the public usage page answers. Null: the configured default decides. */
    @Column(name = "public_usage_allowed")
    private @Nullable Boolean publicUsageAllowed;

    @Version
    @Column(name = "version", nullable = false)
    @ColumnDefault("0")
    private long version;
}

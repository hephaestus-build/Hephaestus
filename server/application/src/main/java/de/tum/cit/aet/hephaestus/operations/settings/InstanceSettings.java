package de.tum.cit.aet.hephaestus.operations.settings;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * Singleton instance-wide settings row (id = {@link #SINGLETON_ID}). Deliberately not
 * workspace-scoped — listed in {@code WorkspaceScopedTables.GLOBAL_TABLES}.
 */
@Entity
@Table(name = "instance_settings")
@Getter
@Setter
@NoArgsConstructor
public class InstanceSettings {

    public static final long SINGLETON_ID = 1L;

    @Id
    private Long id;

    /** Whether the public usage page answers (ADR 0153). Null: the configured default decides. */
    @Column(name = "public_usage_allowed")
    private @Nullable Boolean publicUsageAllowed;

    /**
     * What an instance admin withdrew from the public usage page, in the stored form of {@code PublicUsageState}. Only
     * ever grows: a withdrawal is final.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "public_usage_withdrawn", nullable = false, columnDefinition = "jsonb")
    @ColumnDefault("jsonb_build_array()")
    private List<String> publicUsageWithdrawn = new ArrayList<>();

    @Version
    @Column(name = "version", nullable = false)
    @ColumnDefault("0")
    private long version;
}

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
 * What an instance admin decided about the public usage page: the switch and the withdrawals. One row for the instance
 * (id = {@link #SINGLETON_ID}), in no workspace.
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

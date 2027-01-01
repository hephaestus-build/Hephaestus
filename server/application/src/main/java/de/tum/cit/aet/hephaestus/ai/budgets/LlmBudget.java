package de.tum.cit.aet.hephaestus.ai.budgets;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import lombok.Getter;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/** A choice and the totals for the UTC month of its last charge. The usage triggers own the totals. */
@Getter
@Entity
@Table(
        name = "llm_budget",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_llm_budget_purse",
                        columnNames = {"organization_id", "workspace_id", "purse"}))
public class LlmBudget {
    @Id
    private UUID id;

    @Column(name = "organization_id", insertable = false, updatable = false)
    private @Nullable Long organizationId;

    @Column(name = "workspace_id", updatable = false)
    private @Nullable Long workspaceId;

    @Column(length = 32, nullable = false, updatable = false)
    private String purse;

    @Column(name = "monthly_usd", precision = 12, scale = 2)
    private @Nullable BigDecimal monthlyUsd;

    @Column(name = "account_limit_usd", precision = 10, scale = 2)
    private @Nullable BigDecimal accountLimitUsd;

    @Column(length = 16)
    private @Nullable String origin;

    @Version
    private long version;

    @Column(name = "month_start", nullable = false, insertable = false, updatable = false)
    private LocalDate monthStart;

    @ColumnDefault("0")
    @Column(name = "confirmed_usd", precision = 24, scale = 6, nullable = false, insertable = false, updatable = false)
    private BigDecimal confirmedUsd;

    @ColumnDefault("0")
    @Column(
            name = "upper_bound_usd",
            precision = 24,
            scale = 6,
            nullable = false,
            insertable = false,
            updatable = false)
    private BigDecimal upperBoundUsd;

    @ColumnDefault("0")
    @Column(name = "open_usd", precision = 24, scale = 6, nullable = false, insertable = false, updatable = false)
    private BigDecimal openUsd;

    @ColumnDefault("0")
    @Column(name = "unmeasured_calls", nullable = false, insertable = false, updatable = false)
    private long unmeasuredCalls;

    @ColumnDefault("0")
    @Column(name = "unknown_calls", nullable = false, insertable = false, updatable = false)
    private long unknownCalls;

    public record Choice(
            @Nullable BigDecimal monthlyUsd, @Nullable String origin) {
        public static final Choice NOT_CHOSEN = new Choice(null, null);
    }

    /** Before the first charge of a month the limit stays and all totals read as zero. */
    public record Balance(
            String purse,
            @Nullable BigDecimal monthlyUsd,
            @Nullable String origin,
            BigDecimal confirmedUsd,
            BigDecimal upperBoundUsd,
            BigDecimal openUsd,
            long unmeasuredCalls,
            boolean unknown) {
        public static Balance empty(String purse) {
            return new Balance(purse, null, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, false);
        }

        public BigDecimal spent() {
            return confirmedUsd.add(upperBoundUsd);
        }

        @Nullable
        public LlmBudgetOrigin unlimitedOrigin() {
            return origin == null ? null : LlmBudgetOrigin.valueOf(origin);
        }

        public boolean blocked() {
            return monthlyUsd != null && (unknown || LlmBudgetService.capReached(spent(), monthlyUsd));
        }

        boolean chosen() {
            return monthlyUsd != null || origin != null;
        }
    }
}

package de.tum.cit.aet.hephaestus.workflows.usage;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** The installation owns the budget for model tests and report drafts. */
@Getter
@Entity
@Table(name = "llm_budget")
public class LlmBudget {
    @Id
    @Column(length = 32)
    private String purse;

    @Nullable
    @Column(name = "monthly_usd", precision = 12, scale = 2)
    private BigDecimal monthlyUsd;

    @Nullable
    @Column(length = 16)
    private String origin;

    @Version
    private long version;

    public record Choice(
            @Nullable BigDecimal monthlyUsd, @Nullable String origin) {
        static final Choice NOT_CHOSEN = new Choice(null, null);
    }
}

package de.tum.cit.aet.hephaestus.accounts.operator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/**
 * The one row of the operator statement (ADR 0125 decision 10). While it is missing, the operator has not said anything.
 * {@link OperatorStatementRepository} writes it in SQL.
 */
@Entity
@Immutable
@Table(name = "operator_statement")
@Getter
@NoArgsConstructor
class OperatorStatement {
    @Id
    private Long id;

    @Column(name = "name", length = 200)
    private @Nullable String name;

    @Column(name = "statement_url", length = 2000)
    private @Nullable String statementUrl;

    /** The operator's declaration that it is not the employer of the people who use this server. */
    @Column(name = "not_employer", nullable = false)
    @ColumnDefault("false")
    private boolean notEmployer;

    /** Where a person finds human help, in the operator's words (ADR 0157 decision 12). Plain text with links. */
    @Column(name = "support_resources", length = 4000)
    private @Nullable String supportResources;

    /** A new random value at each change, so each change gives a new tag. */
    @Column(name = "revision", nullable = false)
    @ColumnDefault("gen_random_uuid()")
    private UUID revision;
}

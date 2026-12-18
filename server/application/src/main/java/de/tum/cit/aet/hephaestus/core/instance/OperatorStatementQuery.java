package de.tum.cit.aet.hephaestus.core.instance;

import org.springframework.modulith.NamedInterface;

/** Reads the operator statement of this server. */
@NamedInterface("operator-statement")
public interface OperatorStatementQuery {
    OperatorStatementDTO operatorStatement();
}

/**
 * What other modules can ask Delivery, and what Delivery asks of the module that owns a message. All of it is plain
 * values: no entity, no JSON tree and no Spring type.
 */
@NamedInterface("contract")
@NullMarked
package de.tum.cit.aet.hephaestus.context.commands.contract;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;

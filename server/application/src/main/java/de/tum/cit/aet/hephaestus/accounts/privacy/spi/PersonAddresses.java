package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.Map;
import java.util.Set;

/** The email addresses that a source stores for a person. The module that holds the source answers. */
public interface PersonAddresses {
    /** The person's addresses by provider id, without each address that the source also stores for somebody else. */
    Map<Long, Set<String>> onlyOf(PersonScope person);
}

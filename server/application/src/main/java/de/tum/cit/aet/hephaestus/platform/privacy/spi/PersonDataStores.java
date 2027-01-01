package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** Store ownership inventory checked against the personal-data map. */
@Retention(RetentionPolicy.RUNTIME)
public @interface PersonDataStores {
    String[] value();

    /** Tables erased with a store's frozen selection. They have no separate export or erasure step. */
    Dependent[] dependents() default {};

    @interface Dependent {
        String table();

        String store();
    }
}

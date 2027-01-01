package de.tum.cit.aet.hephaestus.platform.privacy;

import java.util.Map;
import java.util.stream.Collectors;

/** After the last round of a pass, stores still hold rows of the person. An instance admin must resume the request. */
final class PersonDataLeft extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final String rows;

    PersonDataLeft(Map<String, Integer> left) {
        super("Stores still hold rows of the person after the last round");
        rows = left.entrySet().stream()
                .map(store -> store.getKey() + "=" + store.getValue())
                .collect(Collectors.joining(", "));
    }

    /** Each store with its number of rows. It names no key and no value of the person. */
    String rows() {
        return rows;
    }
}

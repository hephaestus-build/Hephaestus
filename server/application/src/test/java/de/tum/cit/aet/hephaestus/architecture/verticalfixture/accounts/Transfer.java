package de.tum.cit.aet.hephaestus.architecture.verticalfixture.accounts;

public final class Transfer {
    public void copy(ReverseLookup lookup) {
        lookup.accept(lookup.workspace());
    }
}

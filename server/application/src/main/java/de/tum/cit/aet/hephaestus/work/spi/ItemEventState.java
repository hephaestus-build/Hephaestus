package de.tum.cit.aet.hephaestus.work.spi;

public enum ItemEventState {
    RECORDED,
    WAITING,
    STARTED,
    WITHHELD,
    EXPIRED;

    public boolean isTerminal() {
        return this == STARTED || this == WITHHELD || this == EXPIRED;
    }
}

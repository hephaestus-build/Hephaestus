package de.tum.cit.aet.hephaestus.mentor.spi;

/**
 * Which catalog numbers a route's model and connection: the instance's or a workspace's own. The two catalogs number
 * their rows apart, so the same model and connection ids can name a model in each.
 */
public enum ModelCatalog {
    INSTANCE,
    WORKSPACE
}

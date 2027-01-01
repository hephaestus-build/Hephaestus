package de.tum.cit.aet.hephaestus.platform.web.image;

/** The one grammar for an image reference a release lock pins: a lowercase name and a sha256 digest, never a tag. */
public final class ImageReference {
    public static final String DIGEST_PINNED = "[a-z0-9][a-z0-9._/:-]*@sha256:[a-f0-9]{64}";

    private ImageReference() {}
}

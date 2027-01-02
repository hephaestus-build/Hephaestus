package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection;

import java.io.Serial;

/**
 * A change of a collection that Outline deleted. Mapped to {@code 422 Unprocessable Entity} by
 * {@link OutlineCollectionControllerAdvice}: the request is well-formed, but the collection does not exist in Outline.
 */
public class UnknownOutlineCollectionException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public UnknownOutlineCollectionException(String collectionId) {
        super("Collection \"" + collectionId + "\" was not found in Outline");
    }
}

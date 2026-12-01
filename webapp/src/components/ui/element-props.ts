import type { RenderProp } from "@ui-sdk/react/primitive";
import type { ComponentProps, JSX } from "react";

/**
 * The props of a part of our own that has no state: the element's own props and UI SDK's `render`.
 * `PartProps` would also take `className`, `style` and `children` as functions of a state that such
 * a part does not have.
 */
export type ElementProps<Tag extends keyof JSX.IntrinsicElements> = ComponentProps<Tag> & {
	render?: RenderProp;
};

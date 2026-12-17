import { cn } from "cn";

type PartClassName<State> = string | ((state: State) => string | undefined);

const partClass = <State>(base: string, className: PartClassName<State> | undefined) =>
	typeof className === "function"
		? (state: State) => cn(base, className(state))
		: cn(base, className);

/**
 * A highlighted item of a list or menu. Its fill is about 1.1:1 against the popover, too faint to find
 * by eye, so an inset outline in the ring colour shows it (WCAG 1.4.11 asks 3:1). `outline-hidden`
 * leaves no outline style, so the highlight sets one.
 */
const highlightedItem =
	"data-highlighted:outline-2 data-highlighted:-outline-offset-2 data-highlighted:outline-solid data-highlighted:outline-ring";

export { highlightedItem, partClass, type PartClassName };

import { cn } from "cn";

type PartClassName<State> = string | ((state: State) => string | undefined);

const partClass = <State>(base: string, className: PartClassName<State> | undefined) =>
	typeof className === "function"
		? (state: State) => cn(base, className(state))
		: cn(base, className);

/**
 * A highlighted item of a list or menu. The part supplies the fill, which is enough for a pointer: the
 * cursor shows the place. The arrow keys have no cursor, so they add an inset outline in the ring
 * colour (WCAG 1.4.11 asks 3:1). UI SDK sets `data-modality` on the list around the item.
 * `outline-hidden` leaves no outline style, so the highlight sets one.
 */
const highlightedItem =
	"in-data-[modality=keyboard]:data-highlighted:outline-2 in-data-[modality=keyboard]:data-highlighted:-outline-offset-2 in-data-[modality=keyboard]:data-highlighted:outline-solid in-data-[modality=keyboard]:data-highlighted:outline-ring";

export { highlightedItem, partClass, type PartClassName };

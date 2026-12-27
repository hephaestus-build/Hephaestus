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

const entryControl =
	"w-full min-w-0 field-surface px-2.5 text-base transition-colors outline-none placeholder:text-muted-foreground focus-visible:border-ring focus-visible:ring-2 focus-visible:ring-focus-halo disabled:cursor-not-allowed disabled:bg-input/50 disabled:opacity-50 aria-invalid:border-destructive md:text-sm dark:disabled:bg-input/80";

/** The active segment has its own fill. A browser selection must not cover the digits. */
const segmentedEntry =
	"field-surface flex h-9 w-full min-w-0 cursor-text items-center rtl:justify-end px-2.5 text-base tabular-nums transition-colors focus-within:border-ring focus-within:ring-2 focus-within:ring-focus-halo aria-invalid:border-destructive data-disabled:pointer-events-none data-disabled:bg-input/50 data-disabled:opacity-50 data-[invalid]:border-destructive md:text-sm dark:data-disabled:bg-input/80 entry-segments";
export { entryControl, segmentedEntry, highlightedItem, partClass, type PartClassName };

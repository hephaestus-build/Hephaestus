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

/**
 * Every floating list looks the same: menu, submenu, select, listbox and command palette. The frame's
 * 14 px corner is the row's 8 px corner plus the 6 px between them, so the two curves run parallel.
 */
const listFrame =
	"z-50 max-h-(--available-height) max-w-(--available-width) overflow-x-hidden overflow-y-auto overscroll-contain rounded-xl bg-popover p-1.5 text-popover-foreground shadow-lg ring-1 ring-foreground/10 outline-none";

/** 32 px for a pointer, 44 px for a finger. */
const listRow = cn(
	"relative flex min-h-8 cursor-default items-center gap-2 rounded-md px-2 py-1.5 text-sm outline-none select-none data-highlighted:bg-accent data-highlighted:text-accent-foreground pointer-coarse:min-h-11 data-disabled:pointer-events-none data-disabled:opacity-50 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
	highlightedItem,
);

/** Names a group of rows. */
const listLabel = "px-2 py-1.5 text-xs font-medium text-muted-foreground";

/** The check of a chosen row, at its end. The row keeps `pe-8` for it. */
const listCheck = "pointer-events-none absolute end-2 flex size-4 items-center justify-center";

/** A phone browser zooms into a field whose text is smaller than 16 px, so a finger gets 16 px. */
const entryControl =
	"w-full min-w-0 field-surface px-2.5 text-base transition-colors outline-none placeholder:text-muted-foreground focus-visible:border-ring focus-visible:ring-2 focus-visible:ring-focus-halo disabled:cursor-not-allowed disabled:bg-input/50 disabled:opacity-50 aria-invalid:border-destructive pointer-fine:text-sm dark:disabled:bg-input/80";

export {
	entryControl,
	highlightedItem,
	listCheck,
	listFrame,
	listLabel,
	listRow,
	partClass,
	type PartClassName,
};

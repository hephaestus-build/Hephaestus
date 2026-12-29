import type { ChangeDetails } from "@ui-sdk/core";
import { createContext, type ReactNode, useContext, useState } from "react";

const Instant = createContext(false);

/**
 * A popup the keyboard opens, or Escape closes, appears and leaves at once (`webapp/DESIGN.md`
 * § Motion). Its content reads `useInstant()` and sets `data-instant`, the attribute UI SDK already
 * puts on a tooltip that opens at once.
 */
function useInstantOpenChange<Reason extends string>(
	onOpenChange: ((open: boolean, details: ChangeDetails<Reason>) => void) | undefined,
	onOpenChangeComplete: ((open: boolean) => void) | undefined,
) {
	const [instant, setInstant] = useState(false);
	const handleOpenChange = (open: boolean, details: ChangeDetails<Reason>) => {
		// Enter or Space on a trigger button arrives as a click with `detail` 0, which UI SDK reports as
		// `programmatic` when the key event was synthetic, as in the story tests.
		const fromKeyboard =
			details.source === "keyboard" ||
			(details.event instanceof MouseEvent &&
				details.event.type === "click" &&
				details.event.detail === 0);
		onOpenChange?.(open, details);
		if (!details.canceled) {
			setInstant(open ? fromKeyboard : details.reason === "escape-key");
		}
	};
	// Cleared once a close finishes, so an open that only the `open` prop makes, with no change
	// details, fades in rather than inheriting the last Escape.
	const handleOpenChangeComplete = (open: boolean) => {
		if (!open) {
			setInstant(false);
		}
		onOpenChangeComplete?.(open);
	};
	return {
		instant,
		onOpenChange: handleOpenChange,
		onOpenChangeComplete: handleOpenChangeComplete,
	};
}

/**
 * **Use it** inside a popup adapter to share the input method with its content.
 * **Not for** product screens. Use Popover, DropdownMenu or Dialog there.
 *
 * Open with a pointer to see the surface emerge from the trigger. Open with Enter
 * or dismiss with Escape to skip the transition. Reduced motion keeps the fade.
 */
function InstantProvider({ instant, children }: { instant: boolean; children?: ReactNode }) {
	return <Instant value={instant}>{children}</Instant>;
}

const useInstant = () => useContext(Instant);

/** Let the scale settle quickly while opacity builds more evenly across the same frames. */
const POPUP_MOTION =
	"transition-[opacity,scale] duration-150 ease-[ease-out,var(--ease-enter)] data-ending-style:duration-100 data-ending-style:ease-exit data-ending-style:opacity-0 data-starting-style:opacity-0 motion-safe:data-ending-style:scale-95 motion-safe:data-starting-style:scale-95 data-instant:transition-none";

/** `none` for a dialog the keyboard summons, such as the command palette, which appears at once. */
const DIALOG_MOTION = {
	default: {
		backdrop:
			"transition-opacity duration-200 ease-enter data-ending-style:duration-150 data-ending-style:ease-exit data-ending-style:opacity-0 data-starting-style:opacity-0",
		panel:
			"transition-[opacity,scale,translate] duration-200 ease-enter data-ending-style:duration-150 data-ending-style:ease-exit data-ending-style:opacity-0 data-starting-style:opacity-0 max-sm:motion-safe:data-ending-style:translate-y-10 max-sm:motion-safe:data-starting-style:translate-y-10 sm:motion-safe:data-ending-style:scale-98 sm:motion-safe:data-starting-style:scale-98",
	},
	none: { backdrop: "", panel: "" },
} as const;

/** Full-width buttons on a phone, with the main one on top. */
const DIALOG_ACTIONS = "flex shrink-0 flex-col-reverse gap-2 pt-2 sm:flex-row sm:justify-end";

export {
	DIALOG_ACTIONS,
	DIALOG_MOTION,
	InstantProvider,
	POPUP_MOTION,
	useInstant,
	useInstantOpenChange,
};

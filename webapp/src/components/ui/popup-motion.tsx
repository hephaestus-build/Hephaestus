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
		setInstant(open ? fromKeyboard : details.reason === "escape-key");
		onOpenChange?.(open, details);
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

function InstantProvider({ instant, children }: { instant: boolean; children?: ReactNode }) {
	return <Instant value={instant}>{children}</Instant>;
}

const useInstant = () => useContext(Instant);

/** Fades and scales from the trigger in 150 ms, the fade alone under reduced motion. */
const POPUP_MOTION =
	"transition-[opacity,scale] duration-150 ease-out data-ending-style:opacity-0 data-starting-style:opacity-0 motion-safe:data-ending-style:scale-95 motion-safe:data-starting-style:scale-95 data-instant:transition-none";

/** `none` for a dialog the keyboard summons, such as the command palette, which appears at once. */
const DIALOG_MOTION = {
	default: {
		backdrop:
			"transition-opacity duration-150 ease-out data-ending-style:opacity-0 data-starting-style:opacity-0",
		content:
			"transition-[opacity,scale] duration-150 ease-out data-ending-style:opacity-0 data-starting-style:opacity-0 motion-safe:data-ending-style:scale-95 motion-safe:data-starting-style:scale-95",
	},
	none: { backdrop: "", content: "" },
} as const;

export { DIALOG_MOTION, InstantProvider, POPUP_MOTION, useInstant, useInstantOpenChange };

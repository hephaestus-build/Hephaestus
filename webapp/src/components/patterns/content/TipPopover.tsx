import type { ReactElement, ReactNode } from "react";

import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover";

export interface TipPopoverProps {
	/** The button that opens the panel. It keeps its own name, classes and data attributes. */
	trigger: ReactElement;
	/** What the button shows. */
	children?: ReactNode;
	/** The panel. It starts with a `PopoverTitle`, which names the panel for a screen reader. */
	content: ReactNode;
	align?: "start" | "center" | "end";
	/** A separate host for the panel when the trigger sits inside a paragraph. */
	container?: HTMLElement;
}

/**
 * A panel of lines, facts or links behind a button. A resting pointer previews it. A press, a tap,
 * Enter or Space opens it and moves focus into it, so a screen reader reads it, and Escape returns
 * focus to the button. Keyboard focus alone does not open it, so Tab passes a row of buttons freely.
 *
 * **Not for** one plain sentence: use `Tooltip` with `toggleable`.
 */
export function TipPopover({
	trigger,
	children,
	content,
	container,
	align = "center",
}: TipPopoverProps) {
	return (
		<Popover openOnHover delay={150} closeDelay={150}>
			<PopoverTrigger render={trigger}>{children}</PopoverTrigger>
			<PopoverContent
				container={container}
				align={align}
				motion="fade"
				// A panel taller than a phone screen scrolls inside itself.
				className="max-h-(--available-height) w-[38ch] overflow-y-auto overscroll-contain"
			>
				{content}
			</PopoverContent>
		</Popover>
	);
}

import { SearchIcon } from "lucide-react";

import { Button } from "@/components/ui/button";
import { Kbd } from "@/components/ui/kbd";
import { COMMAND_PALETTE_SHORTCUT, shortcutAria, shortcutLabel } from "@/lib/keyboard-shortcuts";

export interface CommandPaletteButtonProps {
	onOpen: () => void;
	/** The person points at or focuses the button: a moment to load the palette before the press. */
	onPrepare?: () => void;
}

/**
 * Opens the command palette from the header. It names its shortcut on screen, so a reader learns the
 * key without a tooltip. Below the large breakpoint, it shows the icon only: at 640 CSS pixels the header
 * holds no room for the word and the key cap beside the other header controls.
 */
export function CommandPaletteButton({ onOpen, onPrepare }: CommandPaletteButtonProps) {
	return (
		<Button
			variant="outline"
			className="w-8 text-muted-foreground lg:w-auto"
			aria-keyshortcuts={shortcutAria(COMMAND_PALETTE_SHORTCUT)}
			onClick={onOpen}
			onPointerEnter={onPrepare}
			onFocus={onPrepare}
		>
			<SearchIcon data-icon="inline-start" aria-hidden />
			{/* The name is the text, so the visible word is the start of the name (WCAG 2.5.3). */}
			<span className="max-lg:sr-only">Search</span>{" "}
			<span className="sr-only">pages and actions</span>
			{/* `aria-keyshortcuts` names the key; the key cap is its picture. */}
			<Kbd aria-hidden className="hidden lg:inline-flex">
				{shortcutLabel(COMMAND_PALETTE_SHORTCUT)}
			</Kbd>
		</Button>
	);
}

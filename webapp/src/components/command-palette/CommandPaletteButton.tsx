import { SearchIcon } from "lucide-react";

import { Button } from "@/components/ui/button";
import { Kbd } from "@/components/ui/kbd";
import {
	COMMAND_PALETTE_SHORTCUT_ARIA,
	COMMAND_PALETTE_SHORTCUT_LABEL,
} from "@/lib/keyboard-shortcuts";

export interface CommandPaletteButtonProps {
	onOpen: () => void;
	/** The person points at or focuses the button: a moment to load the palette before the press. */
	onPrepare?: () => void;
}

/**
 * Opens the command palette from the header. It names its shortcut on screen, so a reader learns the
 * key without a tooltip. A phone shows the icon only.
 */
export function CommandPaletteButton({ onOpen, onPrepare }: CommandPaletteButtonProps) {
	return (
		<Button
			variant="outline"
			className="w-8 text-muted-foreground sm:w-auto"
			aria-keyshortcuts={COMMAND_PALETTE_SHORTCUT_ARIA}
			onClick={onOpen}
			onPointerEnter={onPrepare}
			onFocus={onPrepare}
		>
			<SearchIcon data-icon="inline-start" aria-hidden />
			{/* The name is the text, so the visible word is the start of the name (WCAG 2.5.3). */}
			<span className="max-sm:sr-only">Search</span>{" "}
			<span className="sr-only">pages and actions</span>
			{/* `aria-keyshortcuts` names the key; the key cap is its picture. */}
			<Kbd aria-hidden className="hidden sm:inline-flex">
				{COMMAND_PALETTE_SHORTCUT_LABEL}
			</Kbd>
		</Button>
	);
}

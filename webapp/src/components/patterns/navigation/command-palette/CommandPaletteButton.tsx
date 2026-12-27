import { SearchIcon } from "lucide-react";
import type { Ref } from "react";

import { Button } from "@/components/ui/button";
import { Kbd } from "@/components/ui/kbd";
import { COMMAND_PALETTE_SHORTCUT, shortcutAria, shortcutLabel } from "@/lib/keyboard-shortcuts";

export interface CommandPaletteButtonProps {
	ref?: Ref<HTMLButtonElement>;
	onOpen: () => void;
	/** The person points at or focuses the button: a moment to load the palette before the press. */
	onPrepare?: () => void;
}

/**
 * Opens the command palette from the header. It names its shortcut on screen, so a reader learns the
 * key without a tooltip. In less than 768 CSS pixels of header room, it shows the icon only: there the
 * header holds no room for the word and the key cap beside its other controls.
 */
export function CommandPaletteButton({ ref, onOpen, onPrepare }: CommandPaletteButtonProps) {
	return (
		<Button
			ref={ref}
			variant="outline"
			className="w-9 text-muted-foreground @3xl/header:w-auto"
			aria-keyshortcuts={shortcutAria(COMMAND_PALETTE_SHORTCUT)}
			onClick={onOpen}
			onPointerEnter={onPrepare}
			onFocus={onPrepare}
		>
			<SearchIcon aria-hidden />
			{/* The name is the text, so the visible word is the start of the name (WCAG 2.5.3). */}
			<span className="@max-3xl/header:sr-only">Search</span>{" "}
			<span className="sr-only">pages and actions</span>
			{/* `aria-keyshortcuts` names the key; the key cap is its picture. */}
			<Kbd aria-hidden className="hidden @3xl/header:inline-flex">
				{shortcutLabel(COMMAND_PALETTE_SHORTCUT)}
			</Kbd>
		</Button>
	);
}

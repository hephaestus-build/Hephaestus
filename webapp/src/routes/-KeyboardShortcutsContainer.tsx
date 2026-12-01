import { KeyboardShortcutsSheet } from "@/components/keyboard-shortcuts/KeyboardShortcutsSheet";
import { useCommands } from "@/hooks/use-commands";
import { shortcutSheet } from "@/lib/commands/shortcut-sheet";
import { usePlainKeyShortcuts } from "@/lib/commands/use-plain-key-shortcuts";
import { APPLE } from "@/lib/keyboard-shortcuts";

interface KeyboardShortcutsContainerProps {
	sheetOpen: boolean;
	onSheetOpenChange: (open: boolean) => void;
	/** Opens the feedback composer, which the header owns. */
	onSendFeedback: () => void;
}

/**
 * The shortcuts without a modifier, `?` and G then a letter, and the sheet that lists every shortcut.
 * It loads after the page, in its own chunk: the shortcuts with a command key listen in the entry.
 */
export default function KeyboardShortcutsContainer({
	sheetOpen,
	onSheetOpenChange,
	onSendFeedback,
}: KeyboardShortcutsContainerProps) {
	const { commands, run } = useCommands({
		onSendFeedback,
		onShowKeyboardShortcuts: () => onSheetOpenChange(true),
	});
	usePlainKeyShortcuts(commands, run);
	return (
		<KeyboardShortcutsSheet
			open={sheetOpen}
			onOpenChange={onSheetOpenChange}
			groups={shortcutSheet(commands)}
			apple={APPLE}
		/>
	);
}

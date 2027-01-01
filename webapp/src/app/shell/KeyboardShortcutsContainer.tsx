import {
	setCharacterKeyShortcutsOn,
	useCharacterKeyShortcutsOn,
} from "@/app/shell/character-key-shortcuts";
import { shortcutSheet } from "@/app/shell/commands/shortcut-sheet";
import { usePlainKeyShortcuts } from "@/app/shell/commands/use-plain-key-shortcuts";
import { APPLE, useMessageSubmitShortcut } from "@/app/shell/keyboard-shortcuts";
import { KeyboardShortcutsSheet } from "@/app/shell/keyboard-shortcuts/KeyboardShortcutsSheet";
import { useCommands } from "@/app/shell/use-commands";

interface KeyboardShortcutsContainerProps {
	sheetOpen: boolean;
	onSheetOpenChange: (open: boolean) => void;
	/** Opens the feedback composer, which the shell owns. */
	onSendFeedback: () => void;
}

/**
 * The shortcuts without a modifier, `?` and G then a letter, and the sheet that lists every shortcut
 * and turns those off.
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
	const characterKeysOn = useCharacterKeyShortcutsOn();
	const messageKey = useMessageSubmitShortcut();
	return (
		<KeyboardShortcutsSheet
			open={sheetOpen}
			onOpenChange={onSheetOpenChange}
			groups={shortcutSheet(commands, messageKey)}
			apple={APPLE}
			characterKeysOn={characterKeysOn}
			onCharacterKeysOnChange={setCharacterKeyShortcutsOn}
		/>
	);
}

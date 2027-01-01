import type { Command } from "@/app/shell/commands/command-list";
import {
	COMMAND_PALETTE_SHORTCUT,
	isPlainKeyShortcut,
	type KeyboardShortcut,
	SEND_SHORTCUT,
} from "@/app/shell/keyboard-shortcuts";

interface ShortcutSheetEntry {
	id: string;
	label: string;
	shortcut: KeyboardShortcut;
}

export interface ShortcutSheetGroup {
	heading: string;
	entries: readonly ShortcutSheetEntry[];
	characterKeys?: true;
}

/** Navigation follows the same permission checks and key classification as the listener. */
export function shortcutSheet(
	commands: readonly Command[],
	messageKey: "enter" | "mod+enter" = "enter",
): ShortcutSheetGroup[] {
	const general: ShortcutSheetEntry[] = [
		{ id: "search", label: "Search pages and actions", shortcut: COMMAND_PALETTE_SHORTCUT },
	];
	const navigation: ShortcutSheetEntry[] = [];
	for (const { id, label, shortcut } of commands) {
		if (shortcut) {
			const entries = isPlainKeyShortcut(shortcut) ? navigation : general;
			entries.push({ id, label, shortcut });
		}
	}
	const writing: ShortcutSheetEntry[] = [
		{ id: "send", label: "Send feedback draft", shortcut: SEND_SHORTCUT },
	];
	if (commands.some((command) => command.id === "ask-hephaestus")) {
		writing.unshift({
			id: "send-message",
			label: "Send a message",
			shortcut: { keys: [messageKey] },
		});
	}
	return [
		{ heading: "General", entries: general },
		{ heading: "Writing", entries: writing },
		{ heading: "Navigation", entries: navigation, characterKeys: true },
	];
}

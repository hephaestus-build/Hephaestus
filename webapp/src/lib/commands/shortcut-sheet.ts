import { type Command, COMMAND_GROUPS } from "@/lib/commands/command-list";
import {
	COMMAND_PALETTE_SHORTCUT,
	type KeyboardShortcut,
	SEND_SHORTCUT,
} from "@/lib/keyboard-shortcuts";

export interface ShortcutSheetEntry {
	id: string;
	label: string;
	shortcut: KeyboardShortcut;
}

export interface ShortcutSheetGroup {
	heading: string;
	entries: readonly ShortcutSheetEntry[];
	/** Keys that a form listens for. The character key setting does not turn them off. */
	formKeys?: true;
}

/** The palette does not list itself, so its own shortcut heads the actions. */
const SEARCH: ShortcutSheetEntry = {
	id: "search",
	label: "Search pages and actions",
	shortcut: COMMAND_PALETTE_SHORTCUT,
};

/**
 * Send belongs to a form, not to a command that runs from anywhere. The conversation sends on Enter
 * with a mouse or trackpad; a touch screen and the feedback form send on the command key with Enter.
 */
const WHILE_YOU_WRITE: ShortcutSheetGroup = {
	heading: "While you write",
	entries: [
		{ id: "send-message", label: "Send a message to Hephaestus", shortcut: { keys: ["enter"] } },
		{
			id: "send",
			label: "Send on a touch screen, or send feedback",
			shortcut: SEND_SHORTCUT,
		},
	],
	formKeys: true,
};

/**
 * Every shortcut that this person can use, under the palette's headings and in the palette's order.
 * It reads the person's command list, so it names no page that their role cannot open.
 */
export function shortcutSheet(commands: readonly Command[]): ShortcutSheetGroup[] {
	const groups = COMMAND_GROUPS.map((heading) => {
		const entries = commands.flatMap(({ id, label, group, shortcut }) =>
			group === heading && shortcut ? [{ id, label, shortcut }] : [],
		);
		return { heading, entries: heading === "Actions" ? [SEARCH, ...entries] : entries };
	});
	return [...groups.filter(({ entries }) => entries.length > 0), WHILE_YOU_WRITE];
}

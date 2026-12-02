import { useEffect, useEffectEvent, useRef } from "react";

import { useCharacterKeyShortcutsOn } from "@/lib/character-key-shortcuts";
import type { Command } from "@/lib/commands/command-list";
import {
	isComposing,
	isInModalDialog,
	isKeyForFocusedControl,
	isPlainKeyShortcut,
	matchesPress,
} from "@/lib/keyboard-shortcuts";

/** How long the second key of a sequence such as G then P may wait for the first. */
const SEQUENCE_WINDOW_MS = 1500;

/**
 * Runs the commands whose shortcut has no modifier: `?`, and G then a page's letter. A key that a
 * field, a combobox, a menu or an open dialog takes is theirs, and so is a key that an input method
 * composes. A modal dialog also holds a key pressed on the body, as after a press outside it.
 * Any other key between G and the letter cancels the sequence. None of them runs while the person has
 * turned the character key shortcuts off.
 */
export function usePlainKeyShortcuts(
	commands: readonly Command[],
	run: (command: Command) => void,
) {
	const pending = useRef<{ keys: string; at: number } | undefined>(undefined);
	const on = useCharacterKeyShortcutsOn();

	const onKeyDown = useEffectEvent((event: KeyboardEvent) => {
		const first = pending.current;
		pending.current = undefined;
		if (
			!on ||
			event.defaultPrevented ||
			event.repeat ||
			isComposing(event) ||
			isKeyForFocusedControl(event) ||
			isInModalDialog(event)
		) {
			return;
		}
		const plain = commands.flatMap((command) =>
			command.shortcut && isPlainKeyShortcut(command.shortcut)
				? [{ command, keys: command.shortcut.keys }]
				: [],
		);
		const found =
			(first !== undefined && event.timeStamp - first.at < SEQUENCE_WINDOW_MS
				? plain.find(
						({ keys: [start, then] }) =>
							start === first.keys && then !== undefined && matchesPress(event, then),
					)
				: undefined) ??
			plain.find(({ keys: [only, then] }) => then === undefined && matchesPress(event, only));
		if (found) {
			event.preventDefault();
			run(found.command);
			return;
		}
		const start = plain.find(
			({ keys: [key, then] }) => then !== undefined && matchesPress(event, key),
		);
		if (start) {
			pending.current = { keys: start.keys[0], at: event.timeStamp };
		}
	});

	useEffect(() => {
		window.addEventListener("keydown", onKeyDown);
		return () => window.removeEventListener("keydown", onKeyDown);
	}, []);
}

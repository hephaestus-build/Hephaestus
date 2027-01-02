import { matchesShortcut } from "@ui-sdk/core/shortcuts";
import { useShortcut } from "@ui-sdk/react/shortcuts";
import { useRef } from "react";

import { useCharacterKeyShortcutsOn } from "@/app/shell/character-key-shortcuts";
import type { Command } from "@/app/shell/commands/command-list";
import { isPlainKeyShortcut } from "@/app/shell/keyboard-shortcuts";

/** How long the second key of a sequence such as G then P may wait for the first. */
const SEQUENCE_WINDOW_MS = 1500;

/**
 * Runs the commands whose shortcut has no modifier, `?` and G then a page's letter, unless the person
 * has turned the character key shortcuts off.
 */
export function usePlainKeyShortcuts(
	commands: readonly Command[],
	run: (command: Command) => void,
) {
	const on = useCharacterKeyShortcutsOn();
	const started = useRef<{ key: string; at: number } | undefined>(undefined);
	const plain = commands.flatMap((command) =>
		command.shortcut && isPlainKeyShortcut(command.shortcut)
			? [{ command, keys: command.shortcut.keys }]
			: [],
	);
	const presses = plain.flatMap(({ command, keys: [key, second] }) =>
		second === undefined ? [{ command, key }] : [],
	);
	const sequences = plain.flatMap(({ command, keys: [first, second] }) =>
		second === undefined ? [] : [{ command, first, second }],
	);
	// The registry has no sequences, so the second keys register on their own and wait for the first.
	const registered = (keys: readonly string[]) =>
		on && keys.length > 0 ? [...new Set(keys)].join(" ") : null;
	const runFound = (found: { command: Command } | undefined) => {
		if (found) {
			run(found.command);
		}
	};

	useShortcut(registered(presses.map(({ key }) => key)), (event) =>
		runFound(presses.find(({ key }) => matchesShortcut(event, key))),
	);
	useShortcut(registered(sequences.map(({ first }) => first)), (event) => {
		const sequence = sequences.find(({ first }) => matchesShortcut(event, first));
		started.current = sequence && { key: sequence.first, at: performance.now() };
	});
	useShortcut(
		registered(sequences.map(({ second }) => second)),
		(event) => {
			const first = started.current?.key;
			started.current = undefined;
			runFound(
				sequences.find(
					(sequence) => sequence.first === first && matchesShortcut(event, sequence.second),
				),
			);
		},
		{
			when: () =>
				started.current !== undefined &&
				performance.now() - started.current.at < SEQUENCE_WINDOW_MS,
		},
	);
}

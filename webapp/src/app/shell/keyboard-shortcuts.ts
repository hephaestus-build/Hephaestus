import { ariaKeyshortcuts, formatShortcut } from "@ui-sdk/core/shortcuts";
import { useShortcut, type ShortcutHandler } from "@ui-sdk/react/shortcuts";
import type { RefObject } from "react";
import { useMediaQuery } from "@/lib/hooks/use-media-query";

/** Whether the reader's keyboard has Command keys. */
export const APPLE = /Mac|iPhone|iPad|iPod/u.test(navigator.userAgent);

/**
 * A keyboard shortcut, declared once. Its key caps, its `aria-keyshortcuts` value and its match all
 * derive from `keys`, so no key is spelled twice. The keys use UI SDK's notation: `mod` is Command on
 * Apple platforms and Control elsewhere.
 */
export interface KeyboardShortcut {
	/**
	 * One press, such as `["mod+k"]`, or two presses in a row, such as `["g", "p"]`. A space separates
	 * keys that do the same, such as `["mod+b ctrl+b"]`; the key cap shows the first.
	 */
	keys: readonly [string] | readonly [string, string];
}

/** Opens the command palette. Only the platform's key: on a Mac, Ctrl+K deletes to the end of the line. */
export const COMMAND_PALETTE_SHORTCUT = { keys: ["mod+k"] } as const satisfies KeyboardShortcut;
/** Both command keys work on every platform; the key cap shows the platform's own. */
export const SIDEBAR_SHORTCUT = {
	keys: ["mod+b ctrl+b meta+b"],
} as const satisfies KeyboardShortcut;
export const FEEDBACK_SHORTCUT = {
	keys: ["mod+shift+f ctrl+shift+f meta+shift+f"],
} as const satisfies KeyboardShortcut;
/** On touch screens Enter starts a new line. A hardware keyboard can still send with Ctrl or Command. */
export function useMessageSubmitShortcut() {
	return useMediaQuery("(pointer: coarse)") ? "mod+enter" : "enter";
}

/** Sends feedback with either modifier on every platform. */
export const SEND_SHORTCUT = {
	keys: ["mod+enter ctrl+enter meta+enter"],
} as const satisfies KeyboardShortcut;
/** Opens the sheet that lists every shortcut. */
export const SHORTCUTS_SHEET_SHORTCUT = { keys: ["?"] } as const satisfies KeyboardShortcut;

/** G, then the page's letter: the style of GitHub and Linear. */
export function goToShortcut(letter: string): KeyboardShortcut {
	return { keys: ["g", letter] };
}

/**
 * Whether the shortcut uses no modifier, such as `?` or G then P. These listen in a lazy chunk, and only
 * while no control takes the key. A shortcut with a command key listens beside the control that it
 * opens, in the entry chunk, so it works before any chunk loads.
 */
export function isPlainKeyShortcut(shortcut: KeyboardShortcut): boolean {
	return shortcut.keys.every((keys) => !keys.includes("+"));
}

/** What each key cap shows on this platform, in the order of the presses: `["⌘K"]` or `["G", "P"]`. */
export function shortcutKeyCaps(
	{ keys: [first, second] }: KeyboardShortcut,
	apple = APPLE,
): [string, string?] {
	const key = formatShortcut(first, apple);
	return second === undefined ? [key] : [key, formatShortcut(second, apple)];
}

/** The key caps as one line of text, such as `Ctrl+K` or `G P`. */
export function shortcutLabel(shortcut: KeyboardShortcut, apple = APPLE): string {
	return shortcutKeyCaps(shortcut, apple).join(" ");
}

/**
 * The `aria-keyshortcuts` value. ARIA has no notation for two presses in a row: a space separates
 * alternatives, so `G P` would claim that G alone works. A sequence therefore has none.
 */
export function shortcutAria(shortcut: KeyboardShortcut, apple = APPLE): string | undefined {
	if (shortcut.keys.length > 1) {
		return undefined;
	}
	const [keys] = shortcut.keys;
	return [...new Set(ariaKeyshortcuts(keys, apple).split(" "))].join(" ");
}

/**
 * The shell reserves its browser shortcuts even inside a modal. Register them in the focused
 * layer so the SDK consumes the key before the shell checks whether a dialog holds it. After
 * a click on the backdrop, focus can sit on the body while a dialog still blocks the page.
 */
export function useShellShortcut(shortcut: { keys: readonly [string] }, run: ShortcutHandler) {
	useShortcut(shortcut.keys[0], run, { layer: shellShortcutLayer });
}

function shellShortcutLayer() {
	const active = document.activeElement;
	if (active && active !== document.body && active !== document.documentElement) {
		return active;
	}
	return [...document.querySelectorAll('[aria-modal="true"]')].at(-1) ?? document.body;
}

/**
 * A modal dialog in the middle of the page. A side panel, such as a detail level, the Ask Hephaestus
 * panel or a sheet, is modal only to keep focus in it: it is a place of its own, and the search may
 * cover it. UI SDK marks a drawer's content with its side, and a sheet sets its own. A positioned
 * popup also has a side, so a popover made modal would not hold the shortcuts either.
 */
const MODAL_DIALOG = '[aria-modal="true"]:not([data-side])';

/**
 * Whether a modal dialog holds the key press, such as a confirmation or the palette itself. A global
 * shortcut then does nothing, so no overlay opens over a dialog that the person must finish or close
 * first. A side panel does not hold one, and neither does a panel that is not modal, such as the
 * feedback panel. A press outside a dialog that keeps the page from use, such as its dimmed
 * backdrop, leaves focus on the body, so a press there is held while such a dialog is open.
 */
export function isInModalDialog(event: KeyboardEvent): boolean {
	const { target } = event;
	if (target === document.body || target === document.documentElement) {
		return document.querySelector(MODAL_DIALOG) !== null;
	}
	return target instanceof Element && target.closest(MODAL_DIALOG) !== null;
}

/** A form or side panel owns its shortcut only while focus stays inside, including in its text fields. */
export function useFocusedShortcut(
	region: RefObject<HTMLElement | null>,
	keys: string | null,
	run: ShortcutHandler,
	{ allowInInput = true } = {},
) {
	useShortcut(keys, run, {
		layer: region,
		allowInInput,
		when: () => region.current?.contains(document.activeElement) === true,
	});
}

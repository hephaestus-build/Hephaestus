import { ariaKeyshortcuts, formatShortcut, matchesShortcut } from "@ui-sdk/core/shortcuts";

/** Whether the reader's keyboard has Command keys. */
export const APPLE = /Mac|iPhone|iPad|iPod/u.test(navigator.userAgent);

/**
 * A keyboard shortcut, declared once. Its key caps, its `aria-keyshortcuts` value and its match all
 * derive from `keys`, so no key is spelled twice. The keys use UI SDK's notation: `mod` is Command on
 * Apple platforms and Control elsewhere.
 *
 * The app listens with its own `keydown` listeners, not UI SDK's `shortcuts` registry. The registry
 * pauses page shortcuts only under UI SDK's own popups, and the guided tour and the feedback panel
 * are still Base UI. Its typing check also lets a plain letter through in a combobox or an open menu.
 */
export interface KeyboardShortcut {
	/** One press, such as `["mod+k"]`, or two presses in a row, such as `["g", "p"]`. */
	keys: readonly [string] | readonly [string, string];
	/** Command and Control both work on every platform. The key cap names the platform's own. */
	eitherCommandKey?: boolean;
}

/** Opens the command palette. Only the platform's key: on a Mac, Ctrl+K deletes to the end of the line. */
export const COMMAND_PALETTE_SHORTCUT = { keys: ["mod+k"] } as const satisfies KeyboardShortcut;
/** `ui/sidebar` listens for it, on both command keys. */
export const SIDEBAR_SHORTCUT = {
	keys: ["mod+b"],
	eitherCommandKey: true,
} as const satisfies KeyboardShortcut;
export const FEEDBACK_SHORTCUT = {
	keys: ["mod+shift+f"],
	eitherCommandKey: true,
} as const satisfies KeyboardShortcut;
/** Sends what a person wrote in a composer, such as the feedback form. */
export const SEND_SHORTCUT = {
	keys: ["mod+enter"],
	eitherCommandKey: true,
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
export function shortcutKeyCaps(shortcut: KeyboardShortcut, apple = APPLE): string[] {
	return shortcut.keys.map((keys) => formatShortcut(keys, apple));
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
	return shortcut.eitherCommandKey === true
		? [...new Set([ariaKeyshortcuts(keys, false), ariaKeyshortcuts(keys, true)])].join(" ")
		: ariaKeyshortcuts(keys, apple);
}

/**
 * Whether the key press is this one press of a shortcut. Letters follow the layout, and a layout
 * without Latin letters falls back to the physical key (UI SDK's `matchesShortcut`). A key named by its
 * character, such as `?`, matches with or without Shift: the layout decides whether it needs Shift.
 */
export function matchesPress(
	event: KeyboardEvent,
	keys: string,
	{ eitherCommandKey = false, apple = APPLE }: { eitherCommandKey?: boolean; apple?: boolean } = {},
): boolean {
	const variants = /(?:^|\+)[^\sa-z0-9+]$/iu.test(keys) ? [keys, `shift+${keys}`] : [keys];
	const platforms = eitherCommandKey ? [apple, !apple] : [apple];
	return variants.some((variant) =>
		platforms.some((platform) => matchesShortcut(event, variant, platform)),
	);
}

/** Whether the key press runs a one-press shortcut. A press that an input method composes never does. */
export function isShortcut(
	event: KeyboardEvent,
	shortcut: KeyboardShortcut,
	apple = APPLE,
): boolean {
	const [keys, second] = shortcut.keys;
	return (
		second === undefined &&
		!isComposing(event) &&
		matchesPress(event, keys, { eitherCommandKey: shortcut.eitherCommandKey, apple })
	);
}

/**
 * Whether a key without Command, Control or Option belongs to the focused control, so a shortcut must
 * leave it alone: typing, a combobox, an open menu or list, or a dialog that is open over the page.
 */
export function isKeyForFocusedControl(event: KeyboardEvent): boolean {
	return (
		event.target instanceof Element &&
		event.target.closest(
			'input, textarea, select, [contenteditable]:not([contenteditable="false"]), [role="textbox"], [role="combobox"], [role="listbox"], [role="menu"], [role="menubar"], [role="dialog"], [role="alertdialog"]',
		) !== null
	);
}

/**
 * A modal dialog in the middle of the page. A side panel, such as a detail level, the Ask Hephaestus
 * panel or a sheet, is modal only to keep focus in it: it is a place of its own, and the search may
 * cover it. UI SDK marks a drawer's content with its side, and a sheet sets its own. A positioned
 * popup also has a side, so a popover made modal would not hold the shortcuts either.
 */
const MODAL_DIALOG = '[aria-modal="true"]:not([data-side])';

/**
 * Whether a modal dialog holds the key press, such as the guided tour or the palette itself. A global
 * shortcut then does nothing, so no overlay opens over a dialog that the person must finish or close
 * first. A side panel does not hold one, and neither does a panel that is not modal, such as the
 * feedback panel. A press outside a dialog that keeps the page from use, such as the tour's dimmed
 * area, leaves focus on the body, so a press there is held while such a dialog is open.
 */
export function isInModalDialog(event: KeyboardEvent): boolean {
	const { target } = event;
	if (target === document.body || target === document.documentElement) {
		return document.querySelector(MODAL_DIALOG) !== null;
	}
	return target instanceof Element && target.closest(MODAL_DIALOG) !== null;
}

/**
 * Whether this key press belongs to an input method's composition, such as the Enter that confirms a
 * Japanese conversion: it is not a request to submit. Safari can send that Enter after
 * `compositionend`, without `isComposing` but with key code 229, which every composition key carries.
 */
export function isComposing(event: KeyboardEvent): boolean {
	// oxlint-disable-next-line typescript/no-deprecated -- Safari reports the confirming Enter only through keyCode 229.
	return event.isComposing || event.keyCode === 229;
}

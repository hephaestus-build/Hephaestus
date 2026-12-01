const APPLE = /Mac|iPhone|iPad|iPod/u.test(navigator.userAgent);

export const SIDEBAR_SHORTCUT_LABEL = APPLE ? "⌘B" : "Ctrl+B";
/** The sidebar answers Cmd+B and Ctrl+B on every platform. */
export const SIDEBAR_SHORTCUT_ARIA = "Control+B Meta+B";
export const SEND_SHORTCUT_LABEL = APPLE ? "⌘↵" : "Ctrl+Enter";
export const SEND_SHORTCUT_ARIA = APPLE ? "Meta+Enter" : "Control+Enter";
export const FEEDBACK_SHORTCUT_LABEL = APPLE ? "⇧⌘F" : "Ctrl+Shift+F";
export const FEEDBACK_SHORTCUT_ARIA = APPLE ? "Meta+Shift+F" : "Control+Shift+F";
export const COMMAND_PALETTE_SHORTCUT_LABEL = APPLE ? "⌘K" : "Ctrl+K";
export const COMMAND_PALETTE_SHORTCUT_ARIA = APPLE ? "Meta+K" : "Control+K";

/**
 * Whether the key press names this letter. It follows the letter that a label names, so it works on a layout such as
 * Dvorak. A layout without Latin letters never reports the letter, so the physical key stands in there.
 */
function pressedLetter(event: KeyboardEvent, letter: string): boolean {
	return /^[a-z]$/iu.test(event.key)
		? event.key.toLowerCase() === letter
		: event.code === `Key${letter.toUpperCase()}`;
}

/**
 * The key press that opens the command palette: Cmd+K on Apple platforms and Ctrl+K elsewhere, without
 * Shift or Option. On a Mac, Ctrl+K deletes to the end of the line in a text field, so it stays there.
 */
export function isCommandPaletteShortcut(event: KeyboardEvent, apple = APPLE): boolean {
	const command = apple ? event.metaKey && !event.ctrlKey : event.ctrlKey && !event.metaKey;
	return command && !event.shiftKey && !event.altKey && pressedLetter(event, "k");
}

/** The key press that opens the feedback composer. */
export function isFeedbackShortcut(event: KeyboardEvent): boolean {
	return (event.metaKey || event.ctrlKey) && event.shiftKey && pressedLetter(event, "f");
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

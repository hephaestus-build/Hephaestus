import { describe, expect, it } from "vitest";

import {
	COMMAND_PALETTE_SHORTCUT,
	FEEDBACK_SHORTCUT,
	goToShortcut,
	isComposing,
	isInModalDialog,
	isKeyForFocusedControl,
	isShortcut,
	matchesPress,
	SEND_SHORTCUT,
	SHORTCUTS_SHEET_SHORTCUT,
	SIDEBAR_SHORTCUT,
	shortcutAria,
	shortcutKeyCaps,
	shortcutLabel,
} from "./keyboard-shortcuts";

const COMMAND_AND_SHIFT: KeyboardEventInit = { ctrlKey: true, shiftKey: true };

const press = (key: string, code: string, modifiers = COMMAND_AND_SHIFT) =>
	new KeyboardEvent("keydown", { key, code, ...modifiers });

const opensFeedback = (event: KeyboardEvent, apple = false) =>
	isShortcut(event, FEEDBACK_SHORTCUT, apple);
const opensPalette = (event: KeyboardEvent, apple: boolean) =>
	isShortcut(event, COMMAND_PALETTE_SHORTCUT, apple);

/** A key press on this element, as the page's listener sees it. */
function keyOn(element: HTMLElement) {
	document.body.replaceChildren(element);
	const event = new KeyboardEvent("keydown", { key: "g", bubbles: true });
	element.dispatchEvent(event);
	return isKeyForFocusedControl(event);
}

/** Drops UI SDK's left-to-right isolates, which keep a key cap in order on a right-to-left page. */
const plain = (text: string | undefined) => text?.replaceAll(/[⁦⁩]/gu, "");

describe("the feedback shortcut", () => {
	const opens = opensFeedback;

	it("opens on the advertised letter with either command key", () => {
		expect(opens(press("F", "KeyF"))).toBe(true);
		expect(opens(press("f", "KeyF", { metaKey: true, shiftKey: true }))).toBe(true);
		expect(opens(press("f", "KeyF", { ctrlKey: true, shiftKey: true }), true)).toBe(true);
	});

	it("follows the letter on a layout that moves it", () => {
		// Dvorak: the key labelled F sits at the physical Y, and the physical F types U.
		expect(opens(press("F", "KeyY"))).toBe(true);
		expect(opens(press("U", "KeyF"))).toBe(false);
	});

	it("falls back to the physical key on a layout without Latin letters", () => {
		expect(opens(press("А", "KeyF"))).toBe(true);
		expect(opens(press("Ф", "KeyA"))).toBe(false);
	});

	it("needs both modifiers", () => {
		expect(opens(press("F", "KeyF", { shiftKey: true }))).toBe(false);
		expect(opens(press("f", "KeyF", { ctrlKey: true }))).toBe(false);
	});

	it("waits while an input method composes", () => {
		expect(opens(press("F", "KeyF", { ...COMMAND_AND_SHIFT, isComposing: true }))).toBe(false);
	});
});

describe("the command palette shortcut", () => {
	const opens = opensPalette;

	it("opens on Cmd+K on Apple platforms and on Ctrl+K elsewhere", () => {
		expect(opens(press("k", "KeyK", { metaKey: true }), true)).toBe(true);
		expect(opens(press("K", "KeyK", { ctrlKey: true }), false)).toBe(true);
	});

	it("leaves Ctrl+K to a Mac text field, and the Windows key to the system", () => {
		expect(opens(press("k", "KeyK", { ctrlKey: true }), true)).toBe(false);
		expect(opens(press("k", "KeyK", { metaKey: true }), false)).toBe(false);
	});

	it("follows the letter, with the physical key as the fallback", () => {
		// Dvorak: the key labelled K sits at the physical V.
		expect(opens(press("k", "KeyV", { metaKey: true }), true)).toBe(true);
		expect(opens(press("t", "KeyK", { metaKey: true }), true)).toBe(false);
		expect(opens(press("л", "KeyK", { metaKey: true }), true)).toBe(true);
	});

	it("leaves K alone, and K with Shift or Option to other shortcuts", () => {
		expect(opens(press("k", "KeyK", {}), true)).toBe(false);
		expect(opens(press("K", "KeyK", { metaKey: true, shiftKey: true }), true)).toBe(false);
		expect(opens(press("k", "KeyK", { ctrlKey: true, altKey: true }), false)).toBe(false);
	});

	it("waits while an input method composes", () => {
		// Ctrl+K inside a composition on Windows or Linux.
		expect(opens(press("k", "KeyK", { ctrlKey: true, isComposing: true }), false)).toBe(false);
		// oxlint-disable-next-line typescript/no-deprecated -- keyCode 229 is the only signal Safari sends.
		expect(opens(press("k", "KeyK", { metaKey: true, keyCode: 229 }), true)).toBe(false);
	});
});

describe("the send shortcut", () => {
	it("sends on Enter with either command key, and not on Enter alone", () => {
		expect(isShortcut(press("Enter", "Enter", { metaKey: true }), SEND_SHORTCUT, false)).toBe(true);
		expect(isShortcut(press("Enter", "Enter", { ctrlKey: true }), SEND_SHORTCUT, true)).toBe(true);
		expect(isShortcut(press("Enter", "Enter", {}), SEND_SHORTCUT, true)).toBe(false);
	});

	it("leaves the Enter that confirms a conversion to the input method", () => {
		const confirming = press("Enter", "Enter", { metaKey: true, isComposing: true });
		expect(isShortcut(confirming, SEND_SHORTCUT, true)).toBe(false);
	});
});

describe("the keyboard shortcuts sheet's shortcut", () => {
	it("opens on a question mark, whether the layout needs Shift for it or not", () => {
		expect(isShortcut(press("?", "Slash", { shiftKey: true }), SHORTCUTS_SHEET_SHORTCUT)).toBe(
			true,
		);
		// On a German layout, ? is Shift and the key beside 0.
		expect(isShortcut(press("?", "Minus", { shiftKey: true }), SHORTCUTS_SHEET_SHORTCUT)).toBe(
			true,
		);
		expect(isShortcut(press("?", "Slash", {}), SHORTCUTS_SHEET_SHORTCUT)).toBe(true);
	});

	it("leaves the slash and a question mark with a command key alone", () => {
		expect(isShortcut(press("/", "Slash", {}), SHORTCUTS_SHEET_SHORTCUT)).toBe(false);
		expect(
			isShortcut(press("?", "Slash", { shiftKey: true, metaKey: true }), SHORTCUTS_SHEET_SHORTCUT),
		).toBe(false);
	});
});

describe("a Go to shortcut", () => {
	it("is two plain letters that no single key press runs", () => {
		const shortcut = goToShortcut("p");
		expect(isShortcut(press("g", "KeyG", {}), shortcut)).toBe(false);
		expect(matchesPress(press("g", "KeyG", {}), "g")).toBe(true);
		expect(matchesPress(press("G", "KeyG", { shiftKey: true }), "g")).toBe(false);
		expect(matchesPress(press("g", "KeyG", { ctrlKey: true }), "g")).toBe(false);
	});
});

describe("key caps and aria-keyshortcuts", () => {
	it("names the platform's keys", () => {
		expect(plain(shortcutLabel(COMMAND_PALETTE_SHORTCUT, true))).toBe("⌘K");
		expect(plain(shortcutLabel(COMMAND_PALETTE_SHORTCUT, false))).toBe("Ctrl+K");
		expect(plain(shortcutLabel(FEEDBACK_SHORTCUT, true))).toBe("⌘⇧F");
		expect(plain(shortcutLabel(FEEDBACK_SHORTCUT, false))).toBe("Ctrl+Shift+F");
		expect(plain(shortcutLabel(SEND_SHORTCUT, false))).toBe("Ctrl+Enter");
		expect(plain(shortcutLabel(SHORTCUTS_SHEET_SHORTCUT, true))).toBe("?");
		expect(shortcutKeyCaps(goToShortcut("p"), true).map(plain)).toStrictEqual(["G", "P"]);
	});

	it("lists both command keys where both work, and only the platform's elsewhere", () => {
		expect(shortcutAria(SIDEBAR_SHORTCUT, true)).toBe("Control+B Meta+B");
		expect(shortcutAria(SIDEBAR_SHORTCUT, false)).toBe("Control+B Meta+B");
		expect(shortcutAria(COMMAND_PALETTE_SHORTCUT, true)).toBe("Meta+K");
		expect(shortcutAria(COMMAND_PALETTE_SHORTCUT, false)).toBe("Control+K");
	});

	it("gives a sequence no aria-keyshortcuts, which would read it as two alternatives", () => {
		expect(shortcutAria(goToShortcut("p"))).toBeUndefined();
	});
});

describe("isKeyForFocusedControl", () => {
	it("leaves a plain key to a field, a combobox, a menu and a dialog", () => {
		expect(keyOn(document.createElement("input"))).toBe(true);
		expect(keyOn(document.createElement("textarea"))).toBe(true);
		const editable = document.createElement("div");
		editable.setAttribute("contenteditable", "true");
		expect(keyOn(editable)).toBe(true);
		for (const role of ["combobox", "menu", "dialog"]) {
			const owner = document.createElement("div");
			owner.setAttribute("role", role);
			const inside = document.createElement("button");
			owner.append(inside);
			document.body.replaceChildren(owner);
			const event = new KeyboardEvent("keydown", { key: "g", bubbles: true });
			inside.dispatchEvent(event);
			expect(isKeyForFocusedControl(event)).toBe(true);
		}
	});

	it("lets a key on the page or a button through", () => {
		expect(keyOn(document.createElement("button"))).toBe(false);
	});
});

/** A press on a button inside a dialog with these attributes. */
function pressInDialog(attributes: Record<string, string>) {
	const dialog = document.createElement("div");
	for (const [name, value] of Object.entries(attributes)) {
		dialog.setAttribute(name, value);
	}
	const button = document.createElement("button");
	dialog.append(button);
	document.body.replaceChildren(dialog);
	const event = new KeyboardEvent("keydown", { key: "k", ctrlKey: true, bubbles: true });
	button.dispatchEvent(event);
	return isInModalDialog(event);
}

/** A press with focus on no element, as after a press on a dimmed page. */
function onBody() {
	const event = new KeyboardEvent("keydown", { key: "k", ctrlKey: true, bubbles: true });
	document.body.dispatchEvent(event);
	return isInModalDialog(event);
}

describe("isInModalDialog", () => {
	it("holds a global shortcut inside a modal dialog", () => {
		expect(pressInDialog({ role: "dialog", "aria-modal": "true" })).toBe(true);
	});

	it("holds it in a modal dialog opened inside a detail level", () => {
		const level = document.createElement("div");
		level.setAttribute("aria-modal", "true");
		level.dataset.detailDepth = "0";
		const dialog = document.createElement("div");
		dialog.setAttribute("aria-modal", "true");
		const button = document.createElement("button");
		dialog.append(button);
		level.append(dialog);
		document.body.replaceChildren(level);
		const event = new KeyboardEvent("keydown", { key: "k", ctrlKey: true, bubbles: true });
		button.dispatchEvent(event);
		expect(isInModalDialog(event)).toBe(true);
	});

	it("holds one pressed on the body while a modal dialog is open, and only then", () => {
		const dialog = document.createElement("div");
		dialog.setAttribute("aria-modal", "true");
		document.body.replaceChildren(dialog);
		expect(onBody()).toBe(true);
		dialog.dataset.detailDepth = "0";
		expect(onBody()).toBe(false);
		document.body.replaceChildren();
		expect(onBody()).toBe(false);
	});

	it("lets it through in a panel that is not modal", () => {
		expect(pressInDialog({ role: "dialog" })).toBe(false);
		expect(pressInDialog({ role: "dialog", "aria-modal": "false" })).toBe(false);
	});

	it("lets it through in a detail level, which is modal only to keep focus in it", () => {
		expect(pressInDialog({ role: "dialog", "aria-modal": "true", "data-detail-depth": "0" })).toBe(
			false,
		);
	});
});

describe("isComposing", () => {
	it("treats the Enter that confirms a conversion as part of the composition", () => {
		expect(isComposing(new KeyboardEvent("keydown", { key: "Enter", isComposing: true }))).toBe(
			true,
		);
		// Safari sends it after compositionend, with only the composition key code.
		// oxlint-disable-next-line typescript/no-deprecated -- keyCode 229 is the only signal Safari sends.
		expect(isComposing(new KeyboardEvent("keydown", { key: "Enter", keyCode: 229 }))).toBe(true);
	});

	it("lets a plain Enter through", () => {
		// oxlint-disable-next-line typescript/no-deprecated -- keyCode 229 is the only signal Safari sends.
		expect(isComposing(new KeyboardEvent("keydown", { key: "Enter", keyCode: 13 }))).toBe(false);
	});
});

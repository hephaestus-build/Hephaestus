import { describe, expect, it } from "vitest";

import { isCommandPaletteShortcut, isComposing, isFeedbackShortcut } from "./keyboard-shortcuts";

const COMMAND_AND_SHIFT: KeyboardEventInit = { ctrlKey: true, shiftKey: true };

const press = (key: string, code: string, modifiers = COMMAND_AND_SHIFT) =>
	new KeyboardEvent("keydown", { key, code, ...modifiers });

describe("isFeedbackShortcut", () => {
	it("opens on the advertised letter with either command key", () => {
		expect(isFeedbackShortcut(press("F", "KeyF"))).toBe(true);
		expect(isFeedbackShortcut(press("f", "KeyF", { metaKey: true, shiftKey: true }))).toBe(true);
	});

	it("follows the letter on a layout that moves it", () => {
		// Dvorak: the key labelled F sits at the physical Y, and the physical F types U.
		expect(isFeedbackShortcut(press("F", "KeyY"))).toBe(true);
		expect(isFeedbackShortcut(press("U", "KeyF"))).toBe(false);
	});

	it("falls back to the physical key on a layout without Latin letters", () => {
		expect(isFeedbackShortcut(press("А", "KeyF"))).toBe(true);
		expect(isFeedbackShortcut(press("Ф", "KeyA"))).toBe(false);
	});

	it("needs both modifiers", () => {
		expect(isFeedbackShortcut(press("F", "KeyF", { shiftKey: true }))).toBe(false);
		expect(isFeedbackShortcut(press("f", "KeyF", { ctrlKey: true }))).toBe(false);
	});
});

describe("isCommandPaletteShortcut", () => {
	it("opens on Cmd+K on Apple platforms and on Ctrl+K elsewhere", () => {
		expect(isCommandPaletteShortcut(press("k", "KeyK", { metaKey: true }), true)).toBe(true);
		expect(isCommandPaletteShortcut(press("K", "KeyK", { ctrlKey: true }), false)).toBe(true);
	});

	it("leaves Ctrl+K to a Mac text field, and the Windows key to the system", () => {
		expect(isCommandPaletteShortcut(press("k", "KeyK", { ctrlKey: true }), true)).toBe(false);
		expect(isCommandPaletteShortcut(press("k", "KeyK", { metaKey: true }), false)).toBe(false);
	});

	it("follows the letter, with the physical key as the fallback", () => {
		// Dvorak: the key labelled K sits at the physical V.
		expect(isCommandPaletteShortcut(press("k", "KeyV", { metaKey: true }), true)).toBe(true);
		expect(isCommandPaletteShortcut(press("t", "KeyK", { metaKey: true }), true)).toBe(false);
		expect(isCommandPaletteShortcut(press("л", "KeyK", { metaKey: true }), true)).toBe(true);
	});

	it("leaves K alone, and K with Shift or Option to other shortcuts", () => {
		expect(isCommandPaletteShortcut(press("k", "KeyK", {}), true)).toBe(false);
		expect(
			isCommandPaletteShortcut(press("K", "KeyK", { metaKey: true, shiftKey: true }), true),
		).toBe(false);
		expect(
			isCommandPaletteShortcut(press("k", "KeyK", { ctrlKey: true, altKey: true }), false),
		).toBe(false);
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

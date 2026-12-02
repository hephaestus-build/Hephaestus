import { useSyncExternalStore } from "react";

/**
 * Whether the shortcuts without a modifier, `?` and G then a letter, work. They are on until the person
 * turns them off: WCAG 2.2 SC 2.1.4 asks for a way to turn off a shortcut made only of printable keys,
 * which speech input can press by accident. A choice for this browser, not for the account.
 */
const STORAGE_KEY = "hephaestus:character-key-shortcuts";
const OFF = "off";

/** The choice that storage refused, kept until the page closes, so the switch still turns them off. */
let unsaved: boolean | undefined;

function readOn(): boolean {
	if (unsaved !== undefined) {
		return unsaved;
	}
	try {
		return window.localStorage.getItem(STORAGE_KEY) !== OFF;
	} catch {
		return true;
	}
}

const listeners = new Set<() => void>();

/** Another tab's change arrives as a `storage` event; this tab's own change calls the listeners. */
function subscribe(listener: () => void) {
	listeners.add(listener);
	window.addEventListener("storage", listener);
	return () => {
		listeners.delete(listener);
		window.removeEventListener("storage", listener);
	};
}

export function setCharacterKeyShortcutsOn(on: boolean) {
	try {
		if (on) {
			window.localStorage.removeItem(STORAGE_KEY);
		} else {
			window.localStorage.setItem(STORAGE_KEY, OFF);
		}
		unsaved = undefined;
	} catch {
		unsaved = on;
	}
	for (const listener of listeners) {
		listener();
	}
}

/** The same answer for the listener, the switch and the hints in Search, in every tab. */
export function useCharacterKeyShortcutsOn(): boolean {
	return useSyncExternalStore(subscribe, readOn);
}

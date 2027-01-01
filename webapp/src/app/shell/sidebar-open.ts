import { useSyncExternalStore } from "react";

import { useMediaQuery } from "@/lib/hooks/use-media-query";

/** Whether the sidebar is open on a wide window: a choice for this browser, not for the account. */
const STORAGE_KEY = "hephaestus:sidebar";
const OPEN = "open";
const FOLDED = "folded";

/** The choice that storage refused, kept until the page closes. */
let unsaved: string | undefined;

function readChoice(): string | null {
	if (unsaved !== undefined) {
		return unsaved;
	}
	try {
		return window.localStorage.getItem(STORAGE_KEY);
	} catch {
		return null;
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

function setSidebarOpen(open: boolean) {
	const choice = open ? OPEN : FOLDED;
	try {
		window.localStorage.setItem(STORAGE_KEY, choice);
		unsaved = undefined;
	} catch {
		unsaved = choice;
	}
	for (const listener of listeners) {
		listener();
	}
}

/** Until the person chooses, a window below 1024 px starts with the icons only, so the page keeps its room. */
export function useSidebarOpen(): [open: boolean, setOpen: (open: boolean) => void] {
	const choice = useSyncExternalStore(subscribe, readChoice);
	const roomy = useMediaQuery("(min-width: 1024px)");
	return [choice === null ? roomy : choice !== FOLDED, setSidebarOpen];
}

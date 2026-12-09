import { useSyncExternalStore } from "react";

import type { AiChoice } from "@tumaet/hephaestus-sdk/generated/types.gen";

const STORAGE_PREFIX = "hephaestus:browser-assistant:";

/**
 * The person's grant for the assistant built into this browser (ADR 0170 decision 7). The browser is
 * the host, so the grant lives in this browser and names the account: two people who share a browser
 * each turn it on for themselves. Unavailable storage reads as no grant.
 */
function readGrant(accountId: string): boolean {
	try {
		return window.localStorage.getItem(STORAGE_PREFIX + accountId) === "granted";
	} catch {
		return false;
	}
}

const listeners = new Set<() => void>();

function notify() {
	for (const listener of listeners) {
		listener();
	}
}

/** Another tab that turns the grant off unregisters the tools here too, through the `storage` event. */
function subscribe(listener: () => void) {
	listeners.add(listener);
	window.addEventListener("storage", listener);
	return () => {
		listeners.delete(listener);
		window.removeEventListener("storage", listener);
	};
}

export function setBrowserAssistantGrant(accountId: string, granted: boolean) {
	try {
		if (granted) {
			window.localStorage.setItem(STORAGE_PREFIX + accountId, "granted");
		} else {
			window.localStorage.removeItem(STORAGE_PREFIX + accountId);
		}
	} catch {
		// Without storage, the grant cannot be kept, and the tools stay unregistered.
	}
	notify();
}

/** Whether this browser's assistant may use the page tools for this account. False without an account. */
export function useBrowserAssistantGrant(accountId: string | undefined): boolean {
	return useSyncExternalStore(subscribe, () =>
		accountId === undefined ? false : readGrant(accountId),
	);
}

/**
 * No AI registers nothing and hides the setting (ADR 0170 decision 7). In-house does not limit a
 * browser assistant, because the person chose it and its model. An unanswered choice counts as No AI.
 */
export function aiChoiceAllowsBrowserAssistant(choice: AiChoice | null | undefined): boolean {
	return choice === "IN_HOUSE_ONLY" || choice === "CLOUD";
}

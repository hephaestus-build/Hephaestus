import { expect, screen, userEvent, waitFor, within } from "storybook/test";

import { deferred, nextFrame } from "@/test/async";

import { expectDismissed } from "./overlay";

const runningStandIns = new Set<() => void>();

/**
 * A stand-in for a confirmed request. It runs until the play ends it, with `expectPendingKeepsFocus`
 * or `endStandInRequests`, so a slow runner cannot reach a check of the running state after the
 * request already ended. A timer cannot promise that.
 */
export async function standInRequest(): Promise<void> {
	const { promise, resolve } = deferred();
	runningStandIns.add(resolve);
	return promise;
}

/** Ends every running stand-in request, once the play has checked what it shows while they run. */
export function endStandInRequests(): void {
	for (const end of runningStandIns) {
		end();
	}
	runningStandIns.clear();
}

/**
 * Opens a confirmation from its focused trigger with `key`, on its safe choice, named `cancel`.
 * Escape closes only the confirmation and returns focus to the trigger. Then `key` opens it again,
 * and the open dialog is returned. A switch takes only Space.
 */
export async function openConfirmByKeyboard(
	trigger: HTMLElement,
	name: string,
	cancel = "Cancel",
	key: "{Enter}" | "[Space]" = "{Enter}",
): Promise<HTMLElement> {
	trigger.focus();
	await userEvent.keyboard(key);
	await focusedOn(await screen.findByRole("alertdialog", { name }), cancel);
	await userEvent.keyboard("{Escape}");
	await expectDismissed("alertdialog");
	await waitFor(async () => expect(trigger).toHaveFocus());

	await userEvent.keyboard(key);
	const dialog = await screen.findByRole("alertdialog", { name });
	await focusedOn(dialog, cancel);
	return dialog;
}

async function focusedOn(dialog: HTMLElement, name: string) {
	await waitFor(async () => expect(within(dialog).getByRole("button", { name })).toHaveFocus());
}

/**
 * The button named `name` in `container` keeps focus while its request runs: it is pending, not
 * disabled. Chrome moves focus off a button that turned disabled a frame later, so the check waits
 * two frames.
 */
export async function expectPendingKeepsFocus(container: HTMLElement, name: string): Promise<void> {
	await nextFrame();
	await nextFrame();
	try {
		const running = within(container).getByRole("button", { name });
		await expect(running).toHaveAttribute("aria-disabled", "true");
		await expect(running).toHaveFocus();
	} finally {
		// The request ends now, also after a failed check, so the next story starts with none running.
		endStandInRequests();
	}
}

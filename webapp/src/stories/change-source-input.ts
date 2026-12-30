import { expect } from "storybook/test";

interface ChangeSourceActions {
	click: (element: HTMLElement) => Promise<void>;
	keyboard: (keys: string) => Promise<void>;
}

let browserInput: ChangeSourceActions | undefined;

export function setChangeSourceInput(input: ChangeSourceActions) {
	browserInput = input;
}

export function changeSourceInput(fallback: ChangeSourceActions) {
	if (browserInput === undefined && import.meta.env.MODE === "test") {
		throw new Error("The browser test runner did not set up input for the change source story.");
	}
	// Storybook emits synthetic events. UI SDK reports them as programmatic.
	return browserInput === undefined
		? { user: fallback, keyboardSource: "programmatic", pointerSource: "programmatic" }
		: { user: browserInput, keyboardSource: "keyboard", pointerSource: "mouse" };
}

export function summaryControls(input: ChangeSourceActions, label: HTMLElement) {
	const summary = label.closest("summary");
	if (!summary) {
		throw new Error("Missing disclosure summary");
	}
	const { user, keyboardSource } = changeSourceInput(input);
	return {
		click: async () => user.click(summary),
		async pressEnter() {
			// Synthetic Enter does not trigger the browser's default action on a summary.
			if (keyboardSource === "keyboard") {
				await expect(summary).toHaveFocus();
				await user.keyboard("{Enter}");
			} else {
				await user.click(summary);
			}
		},
	};
}

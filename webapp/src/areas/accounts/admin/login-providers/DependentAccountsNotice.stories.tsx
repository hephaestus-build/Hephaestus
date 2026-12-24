import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { DependentAccountsNotice } from "./DependentAccountsNotice";

const onRetry = fn();

const meta = preview.meta({
	component: DependentAccountsNotice,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { removal: "disable", accounts: { status: "ready", count: 1204 } },
});

/** People lose their only way to sign in, for as long as the provider is disabled. */
export const Disable = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"1,204 accounts sign in only with this provider",
		);
		await expect(
			canvas.getByText("Those accounts cannot sign in until you enable the provider again."),
		).toBeVisible();
	},
});

/** The server leaves out a count of 1 to 4, and the warning still says that people depend on it. */
export const FewAccounts = meta.story({
	args: { accounts: { status: "ready", count: undefined } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 to 4 accounts sign in only with this provider")).toBeVisible();
		await expect(canvas.queryByText(/^No account/u)).toBeNull();
	},
});

/** A deleted provider cannot be enabled again, so the consequence names no way back. */
export const Delete = meta.story({
	args: { removal: "delete" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Those accounts lose their only way to sign in.")).toBeVisible();
	},
});

export const NoAccount = meta.story({
	args: { accounts: { status: "ready", count: 0 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No account signs in only with this provider.")).toBeVisible();
	},
});

/** A count that is still loading never reads as no accounts. */
export const Loading = meta.story({
	args: { accounts: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(/^Counting the accounts/u);
		await expect(canvas.queryByText(/^No account/u)).toBeNull();
	},
});

/** A failed count says that the number is not known, and reads it again. */
export const Failed = meta.story({
	args: { accounts: { status: "error", error: { status: 503 }, pending: false, onRetry } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("We could not count the accounts that sign in only with this provider"),
		).toBeVisible();
		await expect(canvas.queryByText(/^No account/u)).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { pending } from "@/test/async";

import { DevSignInForm } from "./DevSignInForm";

const meta = preview.meta({
	component: DevSignInForm,
	args: { onSignIn: fn(async () => undefined) },
	parameters: { layout: "centered" },
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Continue as dev admin" }));
		await expect(args.onSignIn).toHaveBeenCalledWith("dev-admin");
	},
});

export const OtherUsername = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const username = canvas.getByRole("textbox", { name: "Dev username" });
		await userEvent.clear(username);
		await userEvent.type(username, "  ada  ");
		await userEvent.click(canvas.getByRole("button", { name: "Continue as dev admin" }));
		await expect(args.onSignIn).toHaveBeenCalledWith("ada");
	},
});

/** The session request is in flight: the form cannot send a second one. */
export const Pending = meta.story({
	args: { onSignIn: fn(pending) },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Continue as dev admin" }));
		const submit = canvas.getByRole("button", { name: "Continue as dev admin" });
		await expect(submit).toHaveAttribute("aria-busy", "true");
		await expect(submit).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onSignIn).toHaveBeenCalledOnce();
		await expect(canvas.getByRole("textbox", { name: "Dev username" })).toBeDisabled();
	},
});

export const Refused = meta.story({
	args: {
		onSignIn: fn(async () => {
			throw new Error("Dev sign-in failed (403)");
		}),
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Continue as dev admin" }));
		await expect(await canvas.findByText("Dev sign-in failed (403)")).toBeVisible();
		await expect(args.onSignIn).toHaveBeenCalledOnce();
		await expect(canvas.getByRole("button", { name: "Continue as dev admin" })).toBeEnabled();
	},
});

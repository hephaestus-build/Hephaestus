import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { RequestVersionReview } from "./RequestVersionReview";

const meta = preview.meta({
	component: RequestVersionReview,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: {
		versionTitle: "Journey map, version 2",
		onRequest: fn(),
		headingId: "version-heading",
	},
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Request review of Journey map, version 2" }),
		);
		await expect(args.onRequest).toHaveBeenCalledOnce();
	},
});

export const Pending = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Requesting review…" })).toBeVisible();
	},
});

/** The server's reason stays in its own words, and the member can ask again. */
export const Refused = meta.story({
	args: { error: "Your team has no review setup now. Ask a workspace admin to offer one." },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/no review setup now/u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: /^Request review/u })).toBeEnabled();
	},
});

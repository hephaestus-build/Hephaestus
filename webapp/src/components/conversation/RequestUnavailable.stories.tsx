import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";

import { RequestUnavailable } from "./RequestUnavailable";

/**
 * What **Open in app** shows for a request the reader cannot open: unknown, another account's, or
 * one they lost access to. The words are the same for each.
 */
const meta = preview.meta({
	component: RequestUnavailable,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { action: <Button variant="outline">Open your conversation</Button> },
});

/** It says the link may be wrong or not the reader's, and offers their own conversation. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not open this request")).toBeVisible();
		await expect(
			canvas.getByText("The link may be wrong, or the request is not yours."),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Open your conversation" })).toBeVisible();
	},
});

/** Without a way on, only the reason shows. */
export const WithoutAction = meta.story({
	args: { action: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not open this request")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

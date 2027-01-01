import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { inbox } from "@/integrations/github/foundations/fixtures";
import { Notification } from "./Notification";

/** Show the work and the reason it appeared in the GitHub inbox. */
const meta = preview.meta({
	component: Notification,
	parameters: { layout: "padded" },
	args: { item: inbox[0], register: "native" },
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Review requested")).toBeVisible();
		await expect(canvas.getByText("Unread").parentElement).toHaveTextContent(inbox[0].work.title);
	},
});
export const Mentioned = meta.story({ args: { item: inbox[1] } });
export const Read = meta.story({
	args: { item: inbox[2] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Unread")).toBeNull();
		await expect(canvas.getByText("Subscribed")).toBeVisible();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { register: "compact" },
});

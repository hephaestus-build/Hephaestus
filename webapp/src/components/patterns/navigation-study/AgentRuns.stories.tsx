import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Navigation } from "@/stories/navigation/Navigation";

const meta = preview.meta({
	component: Navigation,
	parameters: {
		layout: "fullscreen",
		docs: { story: { inline: false, height: "900px" } },
		chromatic: { viewports: [390, 1440] },
	},
});

/** Main has review details and send decisions. PR #8255 shows the queue. PR #8349 adds mentoring metadata. The combined run list and separate delivery filter are proposed. */
export const Queue = meta.story({
	args: { start: "Runs" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Agent runs", level: 1 })).toBeVisible();
	},
});

/** Main has review details and send decisions. PR #8255 shows the queue. PR #8349 adds mentoring metadata. The combined run list and separate delivery filter are proposed. */
export const History = meta.story({
	args: { start: "History" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Agent runs", level: 1 })).toBeVisible();
	},
});

/** Main has review details and send decisions. PR #8255 shows the queue. PR #8349 adds mentoring metadata. The combined run list and separate delivery filter are proposed. */
export const DeliveryActions = meta.story({
	args: { start: "Delivery actions" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Agent runs", level: 1 })).toBeVisible();
	},
});

/** Main has review details and send decisions. PR #8255 shows the queue. PR #8349 adds mentoring metadata. The combined run list and separate delivery filter are proposed. This view omits conversation text and links. */
export const PrivateTurn = meta.story({
	args: { start: "Private turn" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "Mentoring · Private message", level: 1 }),
		).toBeVisible();
	},
});

/** Main has review details and send decisions. PR #8255 shows the queue. PR #8349 adds mentoring metadata. The combined run list and separate delivery filter are proposed. Switch the label above the page to compare the names in context. */
export const Names = meta.story({
	args: { start: "Runs", compareNames: true },
	play: async ({ canvas, userEvent }) => {
		for (const name of ["Runs", "Execution history", "Agent runs"]) {
			await userEvent.click(canvas.getByRole("radio", { name }));
			await expect(canvas.getByRole("heading", { name, level: 1 })).toBeVisible();
		}
	},
});

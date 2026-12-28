import { expect, fn, waitFor } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";

import { GetStartedPageSection } from "./GetStartedPageSection";

/**
 * Get started on the page that holds the AI choice and the accounts: the first review and the ways to
 * learn, in the page's flow. The account menu links here.
 */
const meta = preview.meta({
	decorators: [withStandardPage],
	component: GetStartedPageSection,
	parameters: { layout: "fullscreen", controls: { include: ["hidden"] } },
	render: (args, { id }) => <GetStartedPageSection {...args} id={id} />,
	args: {
		hidden: false,
		onShow: fn(),
		state: {
			status: "ready",
			setup: [
				{
					id: "first-review",
					title: "Your first practice review",
					status: "to-do",
					summary: "A review of your work can start when you open a pull request.",
				},
			],
			learn: [
				{
					id: "feedback-example",
					title: "Follow an example of feedback",
					summary:
						"A made-up pull request: its feedback card, the lines the review cites, and the revised work.",
					render: <a href="#example" />,
				},
			],
		},
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Get started" })).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: "Follow an example of feedback" }),
		).toHaveAttribute("href", "#example");
		await expect(canvas.queryByRole("button", { name: "Show it again" })).toBeNull();
	},
});

/** The link in the account menu lands on the heading even when the page loads first. */
export const FromAccountMenu = meta.story({
	parameters: { docs: isolatedDocs },
	args: { asked: true },
	play: async ({ canvas }) => {
		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Get started" })).toHaveFocus(),
		);
	},
});

/** The reader hid the offer on their pages; this is where it comes back. */
export const Hidden = meta.story({
	args: { hidden: true },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show it again" }));
		await expect(args.onShow).toHaveBeenCalledOnce();
	},
});

/** Nothing applies to the reader here: no step, and no way to learn. */
export const Empty = meta.story({
	args: { state: { status: "ready", setup: [], learn: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing to set up here.")).toBeVisible();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const ReadFailed = meta.story({
	args: { state: { pending: false, status: "error", onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Try again" })).toBeVisible();
	},
});

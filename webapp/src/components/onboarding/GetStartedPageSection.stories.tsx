import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect, fn } from "storybook/test";

import { GetStartedPageSection } from "./GetStartedPageSection";

/**
 * Get started on the page that holds the AI choice and the accounts: the first review and the ways to
 * learn, in the page's flow. The account menu links here.
 */
const meta = {
	component: GetStartedPageSection,
	tags: ["autodocs"],
	parameters: { layout: "fullscreen" },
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
} satisfies Meta<typeof GetStartedPageSection>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Get started" })).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: "Follow an example of feedback" }),
		).toHaveAttribute("href", "#example");
		await expect(canvas.queryByRole("button", { name: "Show it again" })).toBeNull();
	},
};

/** The reader hid the offer on their pages; this is where it comes back. */
export const Hidden: Story = {
	args: { hidden: true },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show it again" }));
		await expect(args.onShow).toHaveBeenCalledOnce();
	},
};

export const Loading: Story = { args: { state: { status: "loading" } } };

export const ReadFailed: Story = {
	args: { state: { status: "error", onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Try again" })).toBeVisible();
	},
};

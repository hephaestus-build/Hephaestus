import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect } from "storybook/test";

import { LATER_REVIEW_THREAD, REVIEW_THREAD, UNAVAILABLE_REVIEW_THREAD } from "./fixtures";
import { TeamThreadList } from "./TeamThreadList";

const meta = {
	component: TeamThreadList,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: { status: "ready", threads: [REVIEW_THREAD, LATER_REVIEW_THREAD] },
		selectedReviewId: REVIEW_THREAD.reviewId,
		threadLink: (thread) => <a href={`#${thread.reviewId}`} />,
	},
	decorators: [
		(Story) => (
			<div className="max-w-xs">
				<Story />
			</div>
		),
	],
} satisfies Meta<typeof TeamThreadList>;

export default meta;
type Story = StoryObj<typeof meta>;

/** One entry for each sealed review, the latest seal first, with the open one marked. There are no topic threads. */
export const Default: Story = {
	play: async ({ canvas }) => {
		const items = canvas.getAllByRole("listitem");
		await expect(items[0]).toHaveTextContent(/Journey map, version 2/u);
		await expect(items[1]).toHaveTextContent(/Journey map, version 1/u);
		await expect(items[1]).toHaveAttribute("aria-current", "true");
		await expect(canvas.queryByText("Evidence no longer available")).toBeNull();
	},
};

/**
 * A review whose version is no longer available stays in the list with its number and seal time. It never says why
 * the version went, and its title is gone with its content.
 */
export const VersionUnavailable: Story = {
	args: {
		state: { status: "ready", threads: [UNAVAILABLE_REVIEW_THREAD, LATER_REVIEW_THREAD] },
	},
	play: async ({ canvas }) => {
		const items = canvas.getAllByRole("listitem");
		await expect(canvas.getByRole("link", { name: "Version 1" })).toBeVisible();
		await expect(items[1]).toHaveTextContent(/Evidence no longer available/u);
		await expect(items[1]).not.toHaveTextContent(/Journey map|withdrawn|erased|expired/iu);
	},
};

export const Loading: Story = {
	args: { state: { status: "loading", rows: 3 } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
	},
};

export const Error: Story = {
	args: { state: { status: "error", error: new globalThis.Error("Network error") } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reviews could not load")).toBeVisible();
	},
};

export const Empty: Story = {
	args: { state: { status: "ready", threads: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No reviews yet" })).toBeVisible();
	},
};

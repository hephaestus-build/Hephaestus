import { expect, fn } from "storybook/test";

import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { channels, insights } from "@/stories/slack-threads";
import { ThreadNumbers } from "./ThreadNumbers";

const meta = preview.meta({
	component: ThreadNumbers,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready", insights },
		channels,
		listLink: (query) => <a href={`?${query}`} />,
	},
});

/** The threads of the page, those that wait for a reply, and each channel. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const [unanswered] = canvas.getAllByRole("link", { name: "5" });
		await expect(unanswered).toHaveAttribute("href", "?answered=false");
		await expect(canvas.getByRole("link", { name: "18" })).toHaveAttribute(
			"href",
			"?channel=routes",
		);
		await expect(canvas.getByText("#route-planning")).toBeVisible();
		await expect(canvas.queryByRole("status")).not.toBeInTheDocument();
	},
});

/** The filter asks for threads with a reply, so none of them waits for one. */
export const OnlyAnswered = meta.story({
	args: {
		state: {
			status: "ready",
			insights: {
				...insights,
				unanswered: undefined,
				channels: insights.channels.map((row) => ({ ...row, unanswered: undefined })),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("No reply yet")).not.toBeInTheDocument();
	},
});

/** Slack did not say in time whether the reader can read each channel. */
export const Incomplete = meta.story({
	args: { state: { status: "ready", insights: { ...insights, complete: false } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Their threads are missing here.");
	},
});

/** No thread matches. The page shows zero, and no empty table. */
export const NoThreads = meta.story({
	args: {
		state: {
			status: "ready",
			insights: {
				...insights,
				threads: { count: 0, query: "" },
				unanswered: { count: 0, query: "answered=false" },
				messages: 0,
				channels: [],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("0")).toHaveLength(3);
		await expect(canvas.queryByRole("table")).not.toBeInTheDocument();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Failed"), pending: false, onRetry: fn() },
	},
});

/** At 320 CSS pixels the numbers stack, and the table scrolls in its own box. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: async () => {
		await expectNoPageOverflow();
	},
});

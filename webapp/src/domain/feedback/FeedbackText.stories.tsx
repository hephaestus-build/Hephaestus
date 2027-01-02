import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { conversation, pullRequest } from "@/stories/review-items";

import { text, work } from "@/domain/feedback/feedback-text";
import { FeedbackText } from "@/domain/feedback/FeedbackText";

const meta = preview.meta({
	component: FeedbackText,
	parameters: { layout: "padded" },
	args: {
		segments: [
			text("Resolved by the work on 9 September: "),
			work(pullRequest(22)),
			text(" and "),
			work(conversation("#releases")),
			text(" came back clean."),
		],
		as: "p",
		className: "mx-auto max-w-xl text-sm",
	},
});

/** Only work that carries the page of its tool is a link. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const workLink = canvas.getByRole("link", { name: /#22.*opens in a new tab/u });
		await expect(workLink).toHaveAttribute("href", expect.stringContaining("/pull/22"));
		await expect(workLink).toHaveAttribute("target", "_blank");
		// A conversation carries no page, so it stays a word rather than a link that goes nowhere.
		await expect(canvas.queryByRole("link", { name: "#releases" })).toBeNull();
		await expect(canvas.getByText("#releases")).toBeVisible();
	},
});

/** The full stop after a work link stays on the line of the link on a narrow screen. */
export const StopAfterAWorkLink = meta.story({
	args: {
		segments: [text("Your disagreement goes to the Review of "), work(pullRequest(21)), text(".")],
	},
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: /#21.*opens in a new tab/u });
		const held = link.closest(".whitespace-nowrap");
		await expect(held?.lastChild?.textContent).toBe(".");
		// The stop is not repeated in the text after the link.
		await expect(held?.parentElement?.textContent.endsWith("..")).toBe(false);
	},
});

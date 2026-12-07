import { expect, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { expectSettledVisible } from "@/stories/overlay";

import { FiledIssue } from "./FiledIssue";

const meta = preview.meta({
	component: FiledIssue,
	args: {
		title: "Practice page jumps to the top when the filter changes",
		text: "## Problem\n\nChanging the team filter scrolls the page back to the top.\n\n## Expected result\n\nThe page keeps its position.",
	},
	tags: ["autodocs"],
});

/** Closed until the reader asks, so a list of reports stays short. */
export const Default = meta.story({
	play: async ({ canvas, args }) => {
		const issue = canvas.getByRole("button", { name: `The issue as filed: ${args.title}` });
		await expect(issue).toHaveAttribute("aria-expanded", "false");
		await userEvent.tab();
		await expect(issue).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expectSettledVisible(await canvas.findByRole("heading", { name: "Expected result" }));
		await expect(issue).toHaveFocus();
		await userEvent.keyboard(" ");
		await waitFor(async () => {
			await expect(canvas.queryByRole("heading", { name: "Expected result" })).toBeNull();
		});
		await expect(issue).toHaveAttribute("aria-expanded", "false");
		await expect(issue).toHaveFocus();
	},
});

/** A long unbroken string wraps inside the card at 320 pixels. */
export const LongText = meta.story({
	args: {
		title:
			"https://example.org/a/very/long/address/that/has/no/spaces/at/all/and/keeps/going/and/going",
		text: `Seen on ${"/w/acme/practices/".repeat(12)}`,
	},
	decorators: [
		(Story) => (
			<div className="w-full max-w-80">
				<Story />
			</div>
		),
	],
	play: async ({ canvas, args }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: `The issue as filed: ${args.title}` }),
		);
		await expectSettledVisible(await canvas.findByText(/Seen on/u));
	},
});

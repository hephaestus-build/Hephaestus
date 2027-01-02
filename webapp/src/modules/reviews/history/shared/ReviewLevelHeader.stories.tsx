import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";

import { reviewLevel } from "@/modules/reviews/history/shared/review-records";
import { ReviewLevelHeader } from "./ReviewLevelHeader";

/**
 * A Practice reviews level's header. The level's kind names the last crumb, and the title is the
 * record's own name.
 */
const meta = preview.meta({
	component: ReviewLevelHeader,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		path: { behind: [{ label: "Reviews", depth: 0 }], onClose: fn() },
		kind: "review",
		title: "Review of Hephaestus#1423",
	},
	argTypes: { path: { control: false } },
	render: (args) => (
		<InLevelStack entry={reviewLevel("review-1")} path={args.path}>
			{(level) => <ReviewLevelHeader {...args} {...level} />}
		</InLevelStack>
	),
});

export const Default = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { level: 2 })).toHaveTextContent(
			"Review of Hephaestus#1423",
		);
		await expect(panel.getByRole("list", { name: "Path" })).toHaveTextContent("ReviewsReview");
	},
});

/** While the record loads, the kind names the drawer, so it is never nameless. */
export const Loading = meta.story({
	args: { loading: true, title: undefined },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expect(within(panel).getByRole("heading", { level: 2 })).toHaveTextContent(
			"Loading Review",
		);
		await expect(panel.querySelectorAll('[data-slot="skeleton"]').length).toBeGreaterThan(0);
	},
});

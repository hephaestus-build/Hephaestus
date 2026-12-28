import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { OutcomeStrip } from "@/components/practice-vocabulary/OutcomeStrip";
import { InlineLink } from "@/components/ui/inline-link";
import { ItemGroup } from "@/components/ui/item";
import { totalOnly } from "@/stories/practices-across-the-workspace-story-data";

import { WorkspacePracticeRow } from "./WorkspacePracticeRow";

const name = "State how to verify the change";
const meta = preview.meta({
	component: WorkspacePracticeRow,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<ItemGroup variant="outline" aria-label="Practices">
				<Story />
			</ItemGroup>
		),
	],
	args: {
		name,
		link: <InlineLink href="/w/orbit/practices/214">{name}</InlineLink>,
		description: "Give reviewers the steps they need to check your change.",
		split: totalOnly(7),
	},
});

export const Member = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name })).toHaveAttribute(
			"href",
			"/w/orbit/practices/214",
		);
		await expect(canvas.getByRole("img")).toHaveAccessibleName(/^7 people/u);
		await expect(canvas.queryByText("You")).toBeNull();
	},
});

export const SmallGroup = meta.story({
	args: { split: totalOnly(null) },
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Fewer than 5 people")).toBeVisible();
		await expect(canvas.queryByRole("img")).toBeNull();
	},
});

export const Editing = meta.story({
	args: { selection: { checked: false, onChange: fn() } },
	globals: { theme: "dark" },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("img")).toBeNull();
		await userEvent.click(canvas.getByRole("checkbox", { name: `Choose ${name}` }));
		await expect(args.selection?.onChange).toHaveBeenCalledWith(true);
	},
});

export const RecentReviews = meta.story({
	args: {
		sending: "Automatic",
		version: "In use · Version 7",
		outcomes: (
			<div className="space-y-1">
				<OutcomeStrip
					label="Outcomes in the last 30 days"
					slots={[
						{ key: "met", def: OUTCOME_DEFS.MET, count: 9, link: <InlineLink href="#met" /> },
						{ key: "not met", def: OUTCOME_DEFS.NOT_MET, count: 5 },
					]}
				/>
				<p>4 more than previous 30 days</p>
			</div>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "9 met" })).toBeVisible();
		await expect(canvas.getByText("4 more than previous 30 days")).toBeVisible();
	},
});

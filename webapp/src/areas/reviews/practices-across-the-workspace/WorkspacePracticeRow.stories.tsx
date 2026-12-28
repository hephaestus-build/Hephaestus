import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { InlineLink } from "@/components/ui/inline-link";
import { Table, TableBody } from "@/components/ui/table";
import { totalOnly } from "@/stories/practices-across-the-workspace-story-data";

import { WorkspacePracticeRow } from "./WorkspacePracticeRow";

const name = "State how to verify the change";
const meta = preview.meta({
	component: WorkspacePracticeRow,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<Table aria-label="Practices">
				<TableBody>
					<Story />
				</TableBody>
			</Table>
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
		outcomes: {
			workspaceSlug: "orbit",
			practiceSlug: "verify",
			label: "30 days",
			period: {
				from: new Date("2026-03-01T00:00:00Z"),
				to: new Date("2026-03-31T00:00:00Z"),
				reviews: {
					practiceSlug: "verify",
					practiceName: name,
					group: null,
					feedback: null,
					resultsMarkedIncorrect: 0,
					results: { met: 9, notMet: 5, couldNotDetermine: 6, doesNotApply: 0 },
				},
			},
			weeks: [
				{
					start: new Date("2026-03-02T00:00:00Z"),
					met: 4,
					notMet: 3,
					couldNotDetermine: 6,
					doesNotApply: 0,
				},
				{
					start: new Date("2026-03-09T00:00:00Z"),
					met: 5,
					notMet: 2,
					couldNotDetermine: 0,
					doesNotApply: 0,
				},
			],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("link", { name: "9 met results" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /^Weekly results for/u }));
		await expect(await screen.findByText("57%")).toBeVisible();
		await expect(screen.getByText("71%")).toBeVisible();
		await userEvent.keyboard("{Escape}");
	},
});

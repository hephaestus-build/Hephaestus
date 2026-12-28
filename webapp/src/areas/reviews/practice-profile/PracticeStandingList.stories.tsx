import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { InlineLink } from "@/components/ui/inline-link";
import { focusedChanges } from "@/stories/practice-detail-story-mock-data";
import { packagingStanding } from "@/stories/practice-profile-story-mock-data";

import { PracticeStandingList } from "./PracticeStandingList";

const group = {
	slug: "packaging-work",
	name: "Packaging work for review",
	icon: "package",
	color: "indigo",
};
const grouped = { ...focusedChanges, groupSlug: group.slug, groupName: group.name };
const unassigned = {
	...grouped,
	slug: "include-tests",
	name: "Include tests with the change",
	groupSlug: null,
	groupName: null,
	direction: null,
	trendSupport: null,
};

const meta = preview.meta({
	component: PracticeStandingList,
	args: {
		groups: [group],
		practices: [grouped, unassigned],
		practicesByGroup: { [group.slug]: [grouped] },
		standings: { [group.slug]: { ...packagingStanding, groupSlug: group.slug } },
		onOpenGroup: fn(),
		onOpenPractice: fn(),
		feedbackLink: (slug) =>
			slug === grouped.slug && (
				<InlineLink href="#feedback" tone="action">
					Open feedback
				</InlineLink>
			),
	},
});

export const Grouped = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: group.name }));
		await expect(args.onOpenGroup).toHaveBeenCalledWith(group);
		await userEvent.click(canvas.getByRole("button", { name: unassigned.name }));
		await expect(args.onOpenPractice).toHaveBeenCalledWith(unassigned.slug);
		await expect(canvas.queryByText("Not enough to compare")).toBeNull();
		await expect(canvas.getByRole("link", { name: "Open feedback" })).toBeVisible();
		await expect(
			canvas.getByRole("list", { name: `${group.name} practices by standing` }),
		).toBeVisible();
	},
});

export const Filtered = meta.story({
	args: { filter: "STRENGTH" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("0 matching practices");
		await expect(canvas.queryByRole("button", { name: unassigned.name })).toBeNull();
	},
});

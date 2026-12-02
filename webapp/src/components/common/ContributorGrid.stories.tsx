import preview from "#.storybook/preview";

import { STORY_CONTRIBUTORS, STORY_LONG_NAME_CONTRIBUTOR } from "@/stories/people-story-data";

import { ContributorGrid } from "./ContributorGrid";

/**
 * ContributorGrid component for displaying a grid of contributors
 * with customizable layout and loading states.
 */
const meta = preview.meta({
	component: ContributorGrid,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	argTypes: {
		size: {
			control: "select",
			options: ["sm", "md"],
			description: "Size of contributor cards",
		},
		layout: {
			control: "select",
			options: ["compact", "comfortable"],
			description: "Grid density and spacing",
		},
		isLoading: {
			control: "boolean",
			description: "Loading state",
		},
		loadingSkeletonCount: {
			control: "number",
			description: "Number of skeleton items to show when loading",
		},
	},
});

const mockContributors = [...STORY_CONTRIBUTORS.slice(0, 5), STORY_LONG_NAME_CONTRIBUTOR];

/**
 * Grid with multiple contributors in default configuration.
 */
export const Default = meta.story({
	args: {
		contributors: mockContributors,
	},
});

/**
 * Grid in loading state with skeleton placeholders.
 */
export const Loading = meta.story({
	args: {
		contributors: [],
		isLoading: true,
		loadingSkeletonCount: 6,
	},
});

/**
 * Compact grid with small contributor cards.
 */
export const Compact = meta.story({
	args: {
		contributors: mockContributors,
		size: "sm",
		layout: "compact",
	},
});

/**
 * Comfortable grid layout with balanced spacing.
 */
export const Comfortable = meta.story({
	args: {
		contributors: mockContributors,
		layout: "comfortable",
	},
});

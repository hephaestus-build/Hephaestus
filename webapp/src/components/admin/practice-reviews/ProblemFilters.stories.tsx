import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { StatefulPatch } from "@/stories/stateful";

import { ProblemFilters } from "./ProblemFilters";
import type { ProblemsSearch } from "./review-search";
import { STORY_GROUPS, STORY_PRACTICES } from "./story-scope-sources";

const meta = preview.meta({
	component: ProblemFilters,
	tags: ["autodocs"],
	args: {
		search: { severity: undefined },
		onPatch: fn(),
		onReset: fn(),
		onClearScope: fn(),
		groups: STORY_GROUPS,
		practices: STORY_PRACTICES,
		total: 7,
	},
	render: (args) => (
		<StatefulPatch<ProblemsSearch> initial={args.search}>
			{(search, patch) => (
				<ProblemFilters
					{...args}
					search={search}
					onPatch={(change) => {
						patch(change);
						args.onPatch(change);
					}}
				/>
			)}
		</StatefulPatch>
	),
});

export const Flagged = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const filter = canvas.getByRole("button", { name: "Flagged" });
		await userEvent.click(filter);
		await expect(args.onPatch).toHaveBeenCalledWith({ flagged: true });
		await expect(filter).toHaveAttribute("aria-pressed", "true");
		await userEvent.click(filter);
		await expect(args.onPatch).toHaveBeenLastCalledWith({ flagged: undefined });
	},
});

export const NoMatches = meta.story({
	args: { search: { severity: undefined, flagged: true }, total: 0 },
});

export const LoadingPractices = meta.story({
	args: { practices: { options: [], loading: true, isError: false }, total: undefined },
});

export const PracticesError = meta.story({
	args: { practices: { options: [], loading: false, isError: true } },
});

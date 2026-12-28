import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { reviewActivity, rosterActivity, rosterWork } from "@/stories/team-roster-fixtures";
import { orbitTeams } from "@/stories/work-and-people-story-data";
import { TeamRoster } from "./TeamRoster";

const meta = preview.meta({
	component: TeamRoster,
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "orbit",
		reviewLink: (id) => <a href={`#review-${id}`} />,
		teams: orbitTeams,
		activity: { status: "ready", people: rosterActivity },
		open: { status: "ready", work: rosterWork },
		coverage: { status: "ready", members: reviewActivity },
		period: { kind: "preset", preset: "90d" },
		updating: false,
		search: "",
		onSearch: fn(),
		onPeriodChange: fn(),
	},
});
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /No reviews in this period/u }));
		await expect(
			canvas.getByRole("link", { name: reviewActivity[1]?.account.displayName ?? "" }),
		).toBeVisible();
		const chart = canvas.getAllByRole("toolbar", { name: "Contributions by date" }).at(0);
		await expect(chart).toBeVisible();
	},
});
export const Loading = meta.story({
	args: {
		activity: { status: "loading" },
		open: { status: "loading" },
		coverage: { status: "loading" },
	},
});
export const ReadFailed = meta.story({
	args: {
		activity: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false },
		open: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false },
	},
});
export const NoMatches = meta.story({ args: { search: "unknown" } });
export const Member = meta.story({ args: { coverage: undefined } });
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { ActivityWorkLog } from "@/areas/work/activity/ActivityWorkLog";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { orbitPeople, orbitWork } from "@/stories/work-and-people-story-data";
import { PersonPage } from "./PersonPage";

const alex = orbitPeople[0] ?? { id: "7", name: "Alex Rivera", formerMember: false, teams: [] };
const theo = orbitPeople[1] ?? { id: "8", name: "Theo Marsh", formerMember: false, teams: [] };

const meta = preview.meta({
	component: PersonPage,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		workspaceSlug: "orbit",
		state: { status: "ready", person: alex },
		own: false,
	},
});

export const WithWork = meta.story({
	args: {
		work: (
			<ActivityWorkLog
				providerType="GITHUB"
				subject={{ people: "one", login: alex.login }}
				state={{
					status: "ready",
					items: orbitWork.map((item) => ({
						...item,
						lastOccurredAt: new Date(item.lastOccurredAt),
					})),
					stale: false,
					hasMore: false,
					isLoadingMore: false,
					onLoadMore: fn(),
				}}
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Alex Rivera" })).toBeVisible();
		await expect(canvas.getByText("Export queue depth as a metric")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: "Feedback" })).toBeNull();
	},
});
export const NoWork = meta.story({ args: { state: { status: "ready", person: theo } } });
export const FormerMember = meta.story({
	args: { state: { status: "ready", person: { ...theo, formerMember: true } } },
});
export const OwnPage = meta.story({ args: { own: true } });
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Failed = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
});
export const Mobile = WithWork.extend({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const Dark = WithWork.extend({ globals: { theme: "dark" } });

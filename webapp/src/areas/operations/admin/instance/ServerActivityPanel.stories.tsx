import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { ServerActivity } from "@/api/types.gen";
import { expectNoPageOverflow } from "@/stories/reflow";
import { serverActivity, pilotServer } from "@/stories/server-fixtures";
import { pilotOperations } from "@/stories/server-operations";
import { ServerActivityPanel } from "./ServerActivityPanel";

const emptyDays = (days: ServerActivity["current"]) =>
	days.map(({ from }) => ({ from, incoming: 0, reviews: 0, feedback: 0, stoppedForBudget: 0 }));

const lastDay = serverActivity.current.at(-1)?.from ?? serverActivity.asOf;
const incidentActivity: ServerActivity = {
	...serverActivity,
	current: serverActivity.current.map((day) => ({
		...day,
		stoppedForBudget: day.from === lastDay ? 6 : 0,
	})),
	budgetStops: [{ day: lastDay, workspaceId: 2, workspaceName: "Harbour Course" }],
};

const meta = preview.meta({
	component: ServerActivityPanel,
	args: {
		state: { status: "ready", activity: incidentActivity },
		days: pilotOperations.days,
		releases: pilotServer.release?.history,
	},
});

export const WithIncidents = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "1 connection fault on 19 Oct" }));
		await expect(canvas.getByRole("link", { name: "Orbit Labs · Slack" })).toHaveAttribute(
			"href",
			"/admin/workspaces/1#connection-SLACK",
		);
		await userEvent.click(canvas.getByRole("button", { name: "6 budget stops on 19 Oct" }));
		await expect(
			canvas.getByRole("link", { name: "Harbour Course · Review budget" }),
		).toHaveAttribute("href", "/admin/workspaces/2#budget");
		await userEvent.click(canvas.getByRole("radio", { name: "Previous 7 days" }));
		await expect(canvas.queryByRole("link", { name: /Harbour Course/u })).toBeNull();
		await expect(canvas.getByText(/Version 1.0.0 started/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Daily counts" }));
		await expect(canvas.getByRole("table", { name: "Daily server activity counts" })).toBeVisible();
	},
});

export const Empty = meta.story({
	args: {
		days: [],
		releases: [],
		state: {
			status: "ready",
			activity: {
				...serverActivity,
				current: emptyDays(serverActivity.current),
				previous: emptyDays(serverActivity.previous),
				connectionFaults: [],
				budgetStops: [],
			},
		},
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Unavailable = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
});
export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const AtNight = meta.story({ globals: { theme: "dark" } });

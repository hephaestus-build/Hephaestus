import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { exampleReview, pilotOperations, busyOperations } from "@/stories/server-operations";
import { ServerNow } from "./ServerNow";

const meta = preview.meta({
	component: ServerNow,
	args: { state: { status: "ready", renderReview: exampleReview, operations: pilotOperations } },
});
export const InProgress = meta.story({});
export const Busy = meta.story({
	args: { state: { status: "ready", renderReview: exampleReview, operations: busyOperations } },
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByRole("link", { name: /Failed reviews in the last 6 hours/u }),
		).toHaveAttribute("href", "/admin/workspaces?reviews=failed");
		await expect(canvas.getByText("Reviews are waiting")).toBeVisible();
		const table = within(canvas.getByRole("table", { name: /reviews by workspace/iu }));
		await expect(table.getAllByRole("row")).toHaveLength(9);
		await userEvent.click(canvas.getByRole("button", { name: "Show all 40 workspaces" }));
		await expect(table.getAllByRole("row")).toHaveLength(41);
		await userEvent.click(canvas.getByRole("button", { name: "Show fewer workspaces" }));
	},
});
export const NoActivity = meta.story({ args: { workspaceId: 2 } });
export const NoModel = meta.story({
	args: {
		workspaceId: 3,
		state: { status: "ready", renderReview: exampleReview, operations: busyOperations },
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Failed = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false } },
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		const table = canvas.getByRole("table", { name: /reviews by workspace/iu });
		await expect(table.scrollWidth).toBeLessThanOrEqual(table.clientWidth);
	},
});

export const OneQueueGrowing = meta.story({
	args: {
		state: {
			status: "ready",
			operations: {
				...pilotOperations,
				stages: [],
				workspaces: pilotOperations.workspaces.slice(0, 2).map((flow, index) => ({
					...flow,
					stages:
						index === 0
							? [
									{
										stage: "WAITING",
										active: 6,
										delayed: false,
										since: new Date(pilotOperations.asOf.getTime() - 60_000),
									},
								]
							: [],
					holds: [],
					longest: [],
					hours: flow.hours.map(({ start }, hour) => ({
						start,
						failed: 0,
						other: 0,
						arrived: index === 0 ? 1 : 0,
						finished: index === 0 ? 0 : 1,
						open: index === 0 ? hour + 1 : 5 - hour,
					})),
				})),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/The queue grew in .* in both of the last 2 hours/u),
		).toBeVisible();
		await expect(canvas.getByText("Queue growing")).toBeVisible();
	},
});

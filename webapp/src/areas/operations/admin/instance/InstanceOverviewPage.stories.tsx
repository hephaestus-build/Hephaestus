import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { courseMonth, openServer, pilotServer, serverActivity } from "@/stories/server-fixtures";
import {
	exampleReview,
	pilotOperations,
	busyOperations,
	busyWorkspaces,
} from "@/stories/server-operations";
import { InstanceOverviewPage } from "./InstanceOverviewPage";
import { ServerActivityPanel } from "./ServerActivityPanel";

const meta = preview.meta({
	component: InstanceOverviewPage,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	args: {
		operations: { status: "ready", renderReview: exampleReview, operations: pilotOperations },
		state: {
			status: "ready",
			overview: openServer,
			refreshFailed: false,
			pending: false,
			onRetry: fn(),
		},
	},
});

const normalStages = (stages: typeof pilotOperations.stages) =>
	stages.map((stage) => (stage.stage === "WAITING" ? { ...stage, slow: 600 } : stage));
const healthy = {
	...pilotOperations,
	stages: normalStages(pilotOperations.stages),
	workspaces: pilotOperations.workspaces.map((w) => ({ ...w, stages: normalStages(w.stages) })),
};
const healthyActivity = { ...serverActivity, connectionFaults: [] };
export const AllWell = meta.story({
	args: {
		operations: { status: "ready", renderReview: exampleReview, operations: healthy },
		activity: (
			<ServerActivityPanel
				state={{ status: "ready", activity: healthyActivity }}
				days={healthy.days}
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No admin action needed")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /turn on silent mode/iu })).toBeNull();
	},
});

export const PendingDecision = meta.story({
	args: {
		operations: AllWell.input.args.operations,
		state: {
			status: "ready",
			overview: { ...openServer, feedbackToCleanUp: 1 },
			refreshFailed: false,
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("No admin action needed")).toBeNull();
		await expect(canvas.getByRole("link", { name: "Open product feedback" })).toHaveAttribute(
			"href",
			"/admin/feedback#feedback-needs-action",
		);
	},
});
export const OneProblem = meta.story({
	args: {
		operations: AllWell.input.args.operations,
		state: {
			status: "ready",
			overview: {
				...openServer,
				refusedWorkspaces: pilotServer.refusedWorkspaces,
				refusedConnections: pilotServer.refusedConnections,
				release: pilotServer.release,
			},
			refreshFailed: false,
			pending: false,
			onRetry: fn(),
		},
		activity: (
			<ServerActivityPanel
				state={{ status: "ready", activity: serverActivity }}
				days={healthy.days}
				releases={pilotServer.release?.history}
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Show workspaces" })).toHaveAttribute(
			"href",
			"/admin/workspaces?health=refused",
		);
		await expect(canvas.queryByText("No admin action needed")).toBeNull();
	},
});

export const RefusedConnection = meta.story({
	args: {
		activity: (
			<ServerActivityPanel
				state={{ status: "ready", activity: serverActivity }}
				days={pilotOperations.days}
				releases={pilotServer.release?.history}
			/>
		),
		state: {
			status: "ready",
			overview: pilotServer,
			refreshFailed: false,
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Show workspaces" })).toHaveAttribute(
			"href",
			"/admin/workspaces?health=refused",
		);
		await expect(canvas.getAllByText("Slack", { exact: true })[0]).toBeVisible();
		await expect(canvas.getAllByRole("link", { name: "Orbit Labs" })[0]).toHaveAttribute(
			"href",
			"/admin/workspaces/1#connection-SLACK",
		);
		await expect(canvas.getAllByRole("link", { name: "Harbour Course" })[0]).toHaveAttribute(
			"href",
			"/admin/workspaces/2#owner",
		);
		await expect(canvas.getByRole("link", { name: "Choose budgets" })).toHaveAttribute(
			"href",
			"/admin/workspaces?health=no-budget",
		);
	},
});

export const OverviewFailed = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t load the server overview")).toBeVisible();
	},
});

export const PartCouldNotBeChecked = meta.story({
	args: {
		state: {
			status: "ready",
			overview: { ...pilotServer, email: undefined },
			refreshFailed: false,
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus could not check email")).toBeVisible();
		await expect(canvas.queryByText("No admin action needed")).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" }, operations: { status: "loading" } },
});
export const OnAPhone = meta.story({
	...RefusedConnection.input,
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const AtNight = meta.story({
	globals: { theme: "dark" },
});

const busyWeek = (week: typeof serverActivity.current) =>
	week.map(({ from }) => {
		const day = busyOperations.days.find((d) => d.start.getTime() === from.getTime());
		return {
			from,
			incoming: (day?.requested ?? 0) * 3,
			reviews: day?.completed ?? 0,
			feedback: Math.floor((day?.completed ?? 0) * 0.6),
			stoppedForBudget: 0,
		};
	});
const busyActivity = {
	...healthyActivity,
	current: busyWeek(serverActivity.current),
	previous: busyWeek(serverActivity.previous),
	timing: {
		medianSeconds: null,
		samples: null,
		queueShare: null,
		preparationShare: null,
		executionShare: null,
	},
};
export const FortyWorkspaces = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Show paused reviews" })).toHaveAttribute(
			"href",
			"/admin/workspaces?reviews=stuck",
		);
		await expect(canvas.queryByText("No admin action needed")).toBeNull();
	},
	args: {
		operations: { status: "ready", renderReview: exampleReview, operations: busyOperations },
		activity: (
			<ServerActivityPanel
				state={{ status: "ready", activity: busyActivity }}
				days={busyOperations.days}
				releases={pilotServer.release?.history}
			/>
		),
		state: {
			status: "ready",
			overview: {
				...openServer,
				models: openServer.models && {
					...openServer.models,
					confirmedCostUsd: busyOperations.days
						.filter((d) => d.start.toISOString().startsWith(courseMonth))
						.reduce((sum, d) => sum + d.confirmedUsd, 0),
				},
				workspaceCount: busyOperations.workspaces.length,
				activeWorkspaces: busyOperations.workspaces.length,
				visibleMemberships: busyWorkspaces.reduce((n, w) => n + w.memberCount, 0),
			},
			pending: false,
			refreshFailed: false,
			onRetry: fn(),
		},
	},
});

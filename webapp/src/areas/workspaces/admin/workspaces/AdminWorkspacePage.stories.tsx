import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { NOW } from "#screenshot-story";
import type { AdminWorkspaceDetails } from "@/api/types.gen";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { courseLedger, orbitAudit, orbitDetails } from "@/stories/server-fixtures";
import {
	exampleReview,
	pilotOperations,
	busyOperations,
	busyOrbitLedger,
} from "@/stories/server-operations";
import {
	ServerStoryConfigAudit,
	ServerStoryNow,
	ServerStoryWorkspaceBudget,
	ServerStoryWorkspaceUsage,
	usageReport,
} from "@/stories/ServerStoryParts";
import { AdminWorkspacePage } from "./AdminWorkspacePage";

const withoutBudget = {
	...orbitDetails,
	usage: {
		...orbitDetails.usage,
		instanceMonthlyBudgetUsd: undefined,
		instanceBudgetChoice: "NOT_CHOSEN",
	},
} satisfies AdminWorkspaceDetails;

const meta = preview.meta({
	component: AdminWorkspacePage,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	args: {
		state: { status: "ready", details: orbitDetails },
		now: (
			<ServerStoryNow
				state={{ status: "ready", renderReview: exampleReview, operations: pilotOperations }}
				workspaceId={orbitDetails.workspace.id}
			/>
		),
		inboxes: pilotOperations.inboxes.filter((row) => row.workspaceId === orbitDetails.workspace.id),
		lastFeedbackAt: pilotOperations.workspaces.find(
			(w) => w.workspaceId === orbitDetails.workspace.id,
		)?.lastFeedbackAt,
		onChangeBudget: fn(),
		budget: <ServerStoryWorkspaceBudget details={orbitDetails} />,
	},
});

export const WithBudget = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByRole("progressbar", { name: "Shared-model budget used" }),
		).toBeVisible();
		await expect(canvas.getByText("Theo Marsh")).toBeVisible();
		await expect(canvas.getByText("Refused")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Check connection" })).toHaveAttribute(
			"href",
			"/w/orbit/admin/integrations/slack",
		);
		await expect(canvas.getByRole("link", { name: "Manage Slack" })).toHaveAttribute(
			"href",
			"/w/orbit/admin/integrations/slack",
		);
		await expect(canvas.getByRole("link", { name: "Manage Outline" })).toHaveAttribute(
			"href",
			"/w/orbit/admin/integrations/outline",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Change budget" }));
		await expect(args.onChangeBudget).toHaveBeenCalledWith(orbitDetails);
	},
});

function usageDetails(
	usage: AdminWorkspaceDetails["usage"],
	ledger: ReturnType<typeof courseLedger>,
) {
	return (
		<ServerStoryWorkspaceUsage
			workspace={usage}
			fx={undefined}
			detail={{
				status: "ready",
				report: {
					...usageReport(orbitDetails.month),
					...usage,
					...ledger,
				},
			}}
			month={orbitDetails.month}
			now={NOW}
			isCurrentMonth
		/>
	);
}

export const WithUsageAndAudit = meta.story({
	args: {
		usageDetails: usageDetails(
			orbitDetails.usage,
			courseLedger(orbitDetails.workspace.workspaceSlug, orbitDetails.month),
		),
		audit: (
			<ServerStoryConfigAudit
				recent
				search={{}}
				onSearchChange={fn()}
				list={{
					status: "ready",
					rows: [orbitAudit],
					hasMore: false,
					isLoadingMore: false,
					onLoadMore: fn(),
				}}
				total={1}
				read="orbit-audit"
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "By use" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "By day" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "View audit log" })).toBeVisible();
		await expect(canvas.getByText("Ines Okafor")).toBeVisible();
		await expect(canvas.queryByText(/reached around/u)).toBeNull();
		await expect(canvas.getByRole("link", { name: "View audit log" })).toHaveAttribute(
			"href",
			expect.stringContaining("workspaceId=1"),
		);
	},
});

const busyOrbit = {
	...orbitDetails,
	usage: {
		...orbitDetails.usage,
		instanceTotalCostUsd: busyOrbitLedger.instanceTotalCostUsd,
		events: busyOrbitLedger.events,
	},
};
export const BusyWorkspace = meta.story({
	args: {
		...WithUsageAndAudit.input.args,
		state: { status: "ready", details: busyOrbit },
		now: (
			<ServerStoryNow
				state={{ status: "ready", renderReview: exampleReview, operations: busyOperations }}
				workspaceId={busyOrbit.workspace.id}
			/>
		),
		lastFeedbackAt: undefined,
		inboxes: busyOperations.inboxes.filter((row) => row.workspaceId === busyOrbit.workspace.id),
		budget: <ServerStoryWorkspaceBudget details={busyOrbit} />,
		usageDetails: usageDetails(busyOrbit.usage, busyOrbitLedger),
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("A stage is taking longer than usual")).toBeNull();
		await expect(canvas.queryByRole("table", { name: "Longest unusual runs" })).toBeNull();
	},
});

export const WithoutBudget = meta.story({
	args: {
		state: {
			status: "ready",
			details: withoutBudget,
		},
		budget: <ServerStoryWorkspaceBudget details={withoutBudget} />,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not chosen", { exact: true })).toBeVisible();
		await expect(canvas.queryByRole("progressbar")).toBeNull();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const AfterAdoption = meta.story({
	args: { canHandOver: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Make someone else the owner" })).toHaveAttribute(
			"href",
			"/w/orbit/admin/members",
		);
	},
});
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

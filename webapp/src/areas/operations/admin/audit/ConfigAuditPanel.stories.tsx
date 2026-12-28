import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { ConfigAuditEntryView } from "@/api/types.gen";
import { daysBefore, hoursBefore, minutesBefore } from "@/stories/story-clock";

import { ConfigAuditPanel, type ConfigAuditPanelProps } from "./ConfigAuditPanel";

const llmConnectionCreated: ConfigAuditEntryView = {
	id: 2,
	elevatedViaInstanceAdmin: false,
	occurredAt: hoursBefore(20),
	action: "CREATED",
	entityType: "WORKSPACE_LLM_CONNECTION",
	entityId: "12",
	actorKind: "USER",
	actorAccountId: 7,
	actor: { id: 7, displayName: "Ada Lovelace", email: "ada@example.com" },
	workspaceId: 3,
	newValue: JSON.stringify({ displayName: "Acme OpenAI", enabled: false }),
};

const entries: ConfigAuditEntryView[] = [
	{
		id: 3,
		elevatedViaInstanceAdmin: false,
		occurredAt: minutesBefore(60),
		action: "UPDATED",
		entityType: "MODEL_ASSIGNMENT",
		entityId: "PRACTICE_REVIEW",
		actorKind: "USER",
		actorAccountId: 7,
		actor: { id: 7, displayName: "Ada Lovelace", email: "ada@example.com" },
		workspaceId: 3,
		changedKeys: ["timeoutSeconds"],
		oldValue: JSON.stringify({ timeoutSeconds: 600 }),
		newValue: JSON.stringify({ timeoutSeconds: 900 }),
	},
	llmConnectionCreated,
	{
		id: 1,
		elevatedViaInstanceAdmin: false,
		occurredAt: daysBefore(2),
		action: "UPDATED",
		entityType: "WORKSPACE_STATUS",
		entityId: "3",
		actorKind: "SYSTEM",
		workspaceId: 3,
		changedKeys: ["status"],
		oldValue: JSON.stringify({ status: "ACTIVE" }),
		newValue: JSON.stringify({ status: "SUSPENDED" }),
	},
];

/** The list as a read that answered hands it over. */
function loaded(rows: ConfigAuditEntryView[]) {
	return {
		status: "ready",
		rows,
		hasMore: false,
		isLoadingMore: false,
		onLoadMore: fn(),
	} satisfies ConfigAuditPanelProps["list"];
}

const meta = preview.meta({
	component: ConfigAuditPanel,
	parameters: { layout: "padded" },
	args: {
		search: {},
		onSearchChange: fn(),
		resolveWorkspaceName: (id: number) => (id === 3 ? "Acme" : undefined),
		list: loaded(entries),
		total: entries.length,
		read: "all",
		showWorkspace: true,
	},
});

export const InstanceScope = meta.story({
	play: async ({ canvas }) => {
		const [acme] = await canvas.findAllByText("Acme");
		await expect(acme).toBeVisible();
		await expect(await canvas.findByText("System")).toBeVisible();
	},
});

/** One workspace's log names no workspace. */
export const WorkspaceScope = meta.story({
	args: { showWorkspace: false, resolveWorkspaceName: undefined },
});

export const RecentChanges = meta.story({
	args: {
		showWorkspace: false,
		recent: true,
		list: loaded([...entries, { ...llmConnectionCreated, id: 7 }]),
		total: 4,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("row")).toHaveLength(4);
		await expect(canvas.queryByRole("button", { name: "Setting" })).toBeNull();
	},
});

export const Empty = meta.story({
	args: { list: loaded([]), total: 0 },
});

export const FilteredToNothing = meta.story({
	args: {
		search: { entityType: ["MODEL_ASSIGNMENT"], from: "2026-07-01" },
		list: loaded([]),
		total: 0,
	},
});

export const FiltersFromUrl = meta.story({
	args: {
		search: { action: ["CREATED"], entityType: ["WORKSPACE_LLM_CONNECTION"] },
		list: loaded([llmConnectionCreated]),
		total: 1,
	},
});

export const Loading = meta.story({
	args: { list: { status: "loading" }, total: undefined },
});

export const LoadFailed = meta.story({
	args: {
		list: {
			status: "error",
			pending: false,
			error: {
				type: "about:blank",
				title: "Internal Server Error",
				status: 500,
				detail: "The audit store is unavailable.",
			},
			onRetry: fn(),
		},
		total: undefined,
	},
});

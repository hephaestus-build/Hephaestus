import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { ConfigAuditEntryView } from "@/api/types.gen";
import { expectTablePlaceholders } from "@/stories/loading-more";
import { expectSettledVisible } from "@/stories/overlay";
import { orbitAudit } from "@/stories/server-fixtures";
import { minutesBefore } from "@/stories/story-clock";

import { ConfigAuditTable, type ConfigAuditTableProps } from "./ConfigAuditTable";

const impersonatedUpdate: ConfigAuditEntryView = {
	id: 3,
	elevatedViaInstanceAdmin: false,
	occurredAt: minutesBefore(90),
	actorKind: "IMPERSONATED",
	actorAccountId: 42,
	actor: { id: 42, displayName: "Ada Lovelace", email: "ada@example.com" },
	actingAccountId: 7,
	actingActor: { id: 7, displayName: "Grace Hopper", email: "grace@example.com" },
	entityType: "AGENT_CONFIG",
	entityId: "5",
	action: "UPDATED",
	changedKeys: ["modelName", "llmApiKeySet"],
	oldValue: '{"name":"GPT reviewer","modelName":"gpt-4o","llmApiKeySet":false}',
	newValue: '{"name":"GPT reviewer","modelName":"gpt-5","llmApiKeySet":true}',
	workspaceId: 12,
};

const systemCreate: ConfigAuditEntryView = {
	id: 1,
	elevatedViaInstanceAdmin: false,
	occurredAt: minutesBefore(140),
	actorKind: "SYSTEM",
	entityType: "PRACTICE_REVIEW_SETTINGS",
	entityId: "12",
	action: "CREATED",
	changedKeys: ["cooldownMinutes"],
	newValue: '{"cooldownMinutes":30}',
	workspaceId: 12,
};

/** An instance admin changing a setting in a workspace they are not a member of. */
const elevatedUpdate: ConfigAuditEntryView = {
	id: 5,
	elevatedViaInstanceAdmin: true,
	occurredAt: minutesBefore(60),
	actorKind: "USER",
	actorAccountId: 7,
	actor: { id: 7, displayName: "Grace Hopper", email: "grace@example.com" },
	entityType: "PRACTICE_REVIEW_SETTINGS",
	entityId: "12",
	action: "UPDATED",
	changedKeys: ["cooldownMinutes"],
	oldValue: '{"cooldownMinutes":30}',
	newValue: '{"cooldownMinutes":47}',
	workspaceId: 12,
};

const entries: ConfigAuditEntryView[] = [
	{
		id: 4,
		elevatedViaInstanceAdmin: false,
		occurredAt: minutesBefore(75),
		actorKind: "USER",
		actorAccountId: 7,
		actor: { id: 7, displayName: "Grace Hopper", email: "grace@example.com" },
		entityType: "PRACTICE_REVIEW_SETTINGS",
		entityId: "12",
		action: "UPDATED",
		changedKeys: ["cooldownMinutes"],
		oldValue: '{"cooldownMinutes":30,"skipDrafts":true,"deliverToMerged":false}',
		newValue: '{"cooldownMinutes":10,"skipDrafts":true,"deliverToMerged":false}',
		workspaceId: 12,
	},
	impersonatedUpdate,
	{
		id: 2,
		elevatedViaInstanceAdmin: false,
		occurredAt: minutesBefore(110),
		actorKind: "USER",
		actorAccountId: 7,
		actor: { id: 7, displayName: "Grace Hopper", email: "grace@example.com" },
		entityType: "AGENT_CONFIG",
		entityId: "5",
		action: "CREATED",
		changedKeys: ["name", "modelName", "enabled"],
		newValue: '{"name":"GPT reviewer","modelName":"gpt-4o","enabled":true,"llmApiKeySet":true}',
		workspaceId: 12,
	},
	systemCreate,
];

/** A read that stands, with no page left to ask for. */
function loaded(rows: ConfigAuditEntryView[]) {
	return {
		status: "ready",
		rows,
		hasMore: false,
		isLoadingMore: false,
		onLoadMore: fn(),
	} satisfies ConfigAuditTableProps["state"];
}

const meta = preview.meta({
	component: ConfigAuditTable,
	parameters: { layout: "padded" },
	args: {
		state: loaded(entries),
		onFilterActor: fn(),
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		canvas.getByText("Cooldown (minutes): 30 → 10");
		await expect(canvas.getAllByText(/GPT reviewer/u).length).toBeGreaterThan(0);
	},
});

export const Impersonation = meta.story({
	args: { state: loaded([impersonatedUpdate]) },
	play: async ({ canvas, args }) => {
		const actor = canvas.getByRole("button", { name: "Grace Hopper" });
		await expect(actor).toHaveAccessibleDescription("Filter by actor");
		await userEvent.click(actor);
		await expect(args.onFilterActor).toHaveBeenCalledWith(7);
		canvas.getByText(/acting as Ada Lovelace/u);
		canvas.getByText(/not set → ••••••/u);
	},
});

export const SystemActor = meta.story({
	args: { state: loaded([systemCreate]) },
	play: async ({ canvas }) => {
		canvas.getByText("System");
	},
});

export const WithWorkspaceColumn = meta.story({
	args: {
		showWorkspace: true,
		resolveWorkspaceName: (id) => (id === 12 ? "Acme Engineering" : undefined),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Acme Engineering").length).toBeGreaterThan(0);
	},
});

export const MonthlyLimit = meta.story({
	args: { state: loaded([orbitAudit]), showWorkspace: true },
	play: async ({ canvas }) => {
		const setting = canvas.getByRole("cell", { name: /^Shared-model AI budget/u });
		within(setting).getByText(/Monthly limit: No limit → \$/u);
		await userEvent.click(canvas.getByRole("button", { name: /^View details for/u }));
		const detail = within(await screen.findByRole("dialog"));
		await expectSettledVisible(detail.getByText("Monthly limit"));
		await expect(detail.queryByText("monthlyBudgetUsd")).toBeNull();
		await userEvent.click(detail.getByRole("button", { name: "Show raw snapshots" }));
		await expectSettledVisible(await detail.findByText("monthlyBudgetUsd"));
	},
});

export const RowDetail = meta.story({
	play: async ({ canvas }) => {
		const opener = canvas.getByRole("button", {
			name: "View details for Review settings #12, updated, change #4",
		});
		opener.focus();
		await userEvent.keyboard("{Enter}");
		const sheet = await screen.findByRole("dialog", { name: "Review settings #12" });
		const detail = within(sheet);
		await waitFor(async () => expect(sheet).toHaveFocus());
		detail.getByText("Cooldown (minutes)");
		detail.getByText("30");
		detail.getByText("10");

		await userEvent.tab();
		await expect(detail.getByRole("region", { name: "Change details" })).toHaveFocus();
		await userEvent.tab();
		const snapshots = detail.getByRole("button", { name: "Show raw snapshots" });
		await expect(snapshots).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(snapshots).toHaveAttribute("aria-expanded", "true");
		await detail.findByRole("button", { name: "Copy before snapshot" });
		await detail.findByRole("button", { name: "Copy after snapshot" });

		await userEvent.keyboard("{Escape}");
		await waitFor(async () => {
			await expect(screen.queryByRole("dialog", { name: "Review settings #12" })).toBeNull();
			await expect(opener).toHaveFocus();
		});
	},
});

export const EmptyWithFilter = meta.story({
	args: { state: loaded([]), onResetFilters: fn() },
	play: async ({ args, canvas }) => {
		canvas.getByText("No changes match your filters");
		await userEvent.click(canvas.getByRole("button", { name: "Clear filters" }));
		await expect(args.onResetFilters).toHaveBeenCalledOnce();
	},
});

export const EmptyInitial = meta.story({
	args: { state: loaded([]) },
	play: async ({ canvas }) => {
		canvas.getByText("No settings changes yet");
		canvas.getByText(
			"Changes to settings, member roles, feature flags, and AI configuration will appear here.",
		);
	},
});

/** The first read is on its way: the real columns, with no empty state. */
export const Loading = meta.story({
	args: { state: { status: "loading" }, showWorkspace: true },
	play: async ({ canvas }) => {
		canvas.getByRole("columnheader", { name: "Workspace" });
		await expect(canvas.queryByText("No settings changes yet")).toBeNull();
	},
});

/** The first read failed; nothing was read to show, so nothing claims there are no changes. */
export const ErrorState = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 503 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		canvas.getByText(/We could not load the audit log/iu);
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(canvas.queryByText("No settings changes yet")).toBeNull();
	},
});

/** A refused read says why and offers no retry that would be refused again. */
export const Refused = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 403 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		canvas.getByText("You do not have access to the audit log");
		await expect(canvas.queryByRole("button", { name: "Retry" })).toBeNull();
		await expect(canvas.queryByRole("table")).toBeNull();
	},
});

/** A refresh failed: the changes already read stay, marked as possibly out of date. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			...loaded(entries),
			refreshFailure: { error: { status: 503 }, pending: true, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("We could not refresh the audit log");
		await expect(canvas.getByRole("button", { name: /Retrying/u })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		canvas.getByText("Cooldown (minutes): 30 → 10");
	},
});

/** The next page's placeholder rows continue the table in its own columns while it is busy. */
export const LoadMore = meta.story({
	args: { state: { ...loaded(entries), hasMore: true, isLoadingMore: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Loading…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expectTablePlaceholders(canvas.getByRole("table"));
	},
});

/** The next page failed: the first stays readable, and Retry asks again. */
export const LoadMoreFailed = meta.story({
	args: { state: { ...loaded(entries), hasMore: true, loadMoreError: { status: 503 } } },
	play: async ({ canvas }) => {
		canvas.getByText("We could not load more changes");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		canvas.getByText("Cooldown (minutes): 30 → 10");
	},
});

export const ElevatedAccess = meta.story({
	args: { state: loaded([elevatedUpdate]) },
	play: async ({ canvas }) => {
		canvas.getByText("Grace Hopper");
		await expect(canvas.getByText("Elevated")).toBeVisible();
	},
});

export const MemberChangeIsNotBadged = meta.story({
	args: { state: loaded([{ ...elevatedUpdate, elevatedViaInstanceAdmin: false }]) },
	play: async ({ canvas }) => {
		canvas.getByText("Grace Hopper");
		await expect(canvas.queryByText("Elevated")).toBeNull();
	},
});

export const ElevatedRowDetail = meta.story({
	args: { state: loaded([elevatedUpdate]) },
	play: async ({ canvas }) => {
		const [details] = canvas.getAllByRole("button", { name: /^View details for/iu });
		if (!details) {
			throw new Error("The table rendered no rows to open");
		}
		await userEvent.click(details);
		const dialog = within(await screen.findByRole("dialog"));
		dialog.getByText("Access");
		await expectSettledVisible(dialog.getByText(/not a member of/iu));
	},
});

export const ColumnCountMatchesHeader = meta.story({
	args: { showWorkspace: true },
	play: async ({ canvas }) => {
		const headers = canvas.getAllByRole("columnheader");
		const [, firstBodyRow] = canvas.getAllByRole("row");
		if (!firstBodyRow) {
			throw new Error("The table rendered no body rows");
		}
		const cells = within(firstBodyRow).getAllByRole("cell");
		await expect(headers).toHaveLength(cells.length);
	},
});

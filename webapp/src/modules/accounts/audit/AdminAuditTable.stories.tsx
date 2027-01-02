import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { AuthEventView } from "@/api/types.gen";
import { expectTablePlaceholders } from "@/stories/loading-more";
import { expectSettledVisible } from "@/stories/overlay";
import { daysBefore, minutesBefore } from "@/stories/story-clock";

import { AdminAuditTable, type AdminAuditTableProps } from "./AdminAuditTable";

const events: AuthEventView[] = [
	{
		id: 3,
		elevatedViaInstanceAdmin: false,
		occurredAt: minutesBefore(175),
		eventType: "APP_ROLE_CHANGED",
		result: "SUCCESS",
		accountId: 42,
		actingAccountId: 7,
		account: { id: 42, displayName: "Ada Lovelace", email: "ada@example.com" },
		actor: { id: 7, displayName: "Grace Hopper", email: "grace@example.com" },
		details: '{"from":"USER","to":"APP_ADMIN"}',
		workspaceId: 12,
		ipAddress: "203.0.113.7",
		userAgent: "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) Chrome/124.0",
	},
	{
		id: 2,
		elevatedViaInstanceAdmin: false,
		occurredAt: minutesBefore(180),
		eventType: "IMPERSONATION_BEGIN",
		result: "SUCCESS",
		accountId: 42,
		actingAccountId: 7,
		account: { id: 42, displayName: "Ada Lovelace", email: "ada@example.com" },
		actor: { id: 7, displayName: "Grace Hopper", email: "grace@example.com" },
		details: '{"reason":"Investigating a failed sync reported by the student"}',
		ipAddress: "203.0.113.7",
	},
	{
		id: 1,
		elevatedViaInstanceAdmin: false,
		occurredAt: minutesBefore(210),
		eventType: "LOGIN_FAILED",
		result: "FAILURE",
		accountId: 99,
		failureReason: "Email not verified on the GitLab account",
		ipAddress: "198.51.100.4",
		userAgent: "curl/8.4.0",
	},
];

const elevatedAccess: AuthEventView = {
	id: 9,
	elevatedViaInstanceAdmin: true,
	occurredAt: minutesBefore(60),
	eventType: "WORKSPACE_ELEVATION",
	result: "SUCCESS",
	accountId: 7,
	account: { id: 7, displayName: "Grace Hopper", email: "grace@example.com" },
	workspaceId: 12,
	ipAddress: "203.0.113.7",
	userAgent: "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) Chrome/124.0",
};

/** A read that stands, with no page left to ask for. */
function loaded(rows: AuthEventView[]) {
	return {
		status: "ready",
		rows,
		hasMore: false,
		isLoadingMore: false,
		onLoadMore: fn(),
	} satisfies AdminAuditTableProps["state"];
}

const meta = preview.meta({
	component: AdminAuditTable,
	parameters: { layout: "padded" },
	args: {
		state: loaded(events),
		onFilterAccount: fn(),
		onFilterActor: fn(),
	},
});

export const Default = meta.story({
	play: async ({ canvas, args }) => {
		canvas.getByText("Failure");
		const row = canvas.getByRole("row", { name: /Instance role changed/u });
		const account = within(row).getByRole("button", { name: "Ada Lovelace" });
		await expect(account).toHaveAccessibleDescription("Filter by account");
		await userEvent.click(account);
		await expect(args.onFilterAccount).toHaveBeenCalledWith(42);
		await expect(args.onFilterActor).not.toHaveBeenCalled();
		const actor = within(row).getByRole("button", { name: "Grace Hopper" });
		await expect(actor).toHaveAccessibleDescription("Filter by actor");
		await userEvent.click(actor);
		await expect(args.onFilterActor).toHaveBeenCalledWith(7);
	},
});

export const DeletedAccountFallback = meta.story({
	args: {
		state: loaded([
			{
				id: 5,
				elevatedViaInstanceAdmin: false,
				occurredAt: minutesBefore(120),
				eventType: "ACCOUNT_DELETED",
				result: "SUCCESS",
				accountId: 1234,
				ipAddress: "203.0.113.9",
			},
		]),
	},
	play: async ({ canvas }) => {
		canvas.getByText("#1234");
	},
});

export const RowDetail = meta.story({
	play: async ({ canvas }) => {
		const opener = canvas.getByRole("button", {
			name: "View details for Instance role changed, Ada Lovelace, event #3",
		});
		opener.focus();
		await userEvent.keyboard("{Enter}");
		const sheet = await screen.findByRole("dialog", { name: "Instance role changed" });
		const detail = within(sheet);
		await waitFor(async () => expect(sheet).toHaveFocus());
		await expectSettledVisible(detail.getByText("User agent"));
		detail.getByText("Workspace");

		await userEvent.tab();
		await expect(detail.getByRole("region", { name: "Event details" })).toHaveFocus();
		await userEvent.tab();
		await expect(detail.getByRole("button", { name: "Copy raw data" })).toHaveFocus();
		// Keyboard focus opened the hint of the button. One Escape closes the hint and the sheet.
		await expect(await screen.findByRole("tooltip")).toHaveTextContent("Copy raw data");
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(screen.queryByRole("tooltip")).toBeNull());
		await waitFor(async () => {
			await expect(screen.queryByRole("dialog", { name: "Instance role changed" })).toBeNull();
			await expect(opener).toHaveFocus();
		});
	},
});

export const ElevatedWorkspaceAccess = meta.story({
	args: { state: loaded([elevatedAccess]) },
	play: async ({ canvas }) => {
		canvas.getByText("Workspace reached as instance admin");
		await expect(canvas.getByText("Elevated")).toBeVisible();
	},
});

export const ElevatedRowDetail = meta.story({
	args: { state: loaded([elevatedAccess]) },
	play: async ({ canvas }) => {
		const [details] = canvas.getAllByRole("button", { name: /^View details for/iu });
		if (!details) {
			throw new Error("The table rendered no rows to open");
		}
		await userEvent.click(details);
		await expectSettledVisible(await screen.findByText("Access"));
		screen.getByText(/not a member of/iu);
	},
});

export const UnelevatedRowHasNoBadge = meta.story({
	args: { state: loaded([{ ...elevatedAccess, elevatedViaInstanceAdmin: false }]) },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Elevated")).toBeNull();
	},
});

export const EmptyInitial = meta.story({
	args: { state: loaded([]) },
	play: async ({ canvas }) => {
		canvas.getByText("No events yet");
		canvas.getByText(/Sign-ins, role changes/iu);
	},
});

export const EmptyWithFilter = meta.story({
	args: { state: loaded([]), onResetFilters: fn() },
	play: async ({ args, canvas }) => {
		canvas.getByText("No events match your filters");
		await userEvent.click(canvas.getByRole("button", { name: "Clear filters" }));
		await expect(args.onResetFilters).toHaveBeenCalledOnce();
	},
});

/** The first read failed; nothing was read to show, so nothing claims the log is empty. */
export const ErrorState = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 503 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		canvas.getByText(/We could not load the change log/iu);
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(canvas.queryByText("No events yet")).toBeNull();
	},
});

/** A refused read says why and offers no retry that would be refused again. */
export const Refused = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 403 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		canvas.getByText("You do not have access to the change log");
		await expect(canvas.queryByRole("button", { name: "Retry" })).toBeNull();
		await expect(canvas.queryByRole("table")).toBeNull();
	},
});

/** A refresh failed: the events already read stay, marked as possibly out of date. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			...loaded(events),
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("We could not refresh the change log");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(canvas.getAllByRole("button", { name: /^View details for/iu })).toHaveLength(3);
	},
});

/** The next page's placeholder rows continue the table in its own columns while it is busy. */
export const LoadingMore = meta.story({
	args: { state: { ...loaded(events), hasMore: true, isLoadingMore: true } },
	play: async ({ canvas }) => {
		await expectTablePlaceholders(canvas.getByRole("table"));
		await expect(canvas.getByRole("button", { name: "Loading…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** The next page failed: the first stays readable, and Retry asks again. */
export const LoadMoreFailed = meta.story({
	args: { state: { ...loaded(events), hasMore: true, loadMoreError: { status: 503 } } },
	play: async ({ canvas }) => {
		canvas.getByText("We could not load more events");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(canvas.getAllByRole("button", { name: /^View details for/iu })).toHaveLength(3);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		canvas.getByRole("columnheader", { name: "Event" });
		await expect(canvas.queryByText("No events yet")).toBeNull();
	},
});

export const ColumnCountMatchesHeader = meta.story({
	args: {},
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

export const OrganizationRoleChanged = meta.story({
	args: {
		state: loaded([
			{
				id: 20,
				occurredAt: daysBefore(2),
				eventType: "ORGANIZATION_ROLE_CHANGED",
				result: "SUCCESS",
				elevatedViaInstanceAdmin: false,
				accountId: 7,
				account: { id: 7, displayName: "Grace Hopper" },
				actingAccountId: 42,
				details: '{"organizationAdmin":true}',
			},
		]),
	},
	play: async ({ canvas }) => {
		canvas.getByText("High-risk event:");
		await userEvent.click(
			canvas.getByRole("button", {
				name: "View details for Organization role changed, Grace Hopper, event #20",
			}),
		);
		const detail = within(await screen.findByRole("dialog", { name: "Organization role changed" }));
		await expectSettledVisible(detail.getByText("Raw data"));
		await expect(detail.getByText("Raw data").nextElementSibling).toHaveTextContent(
			'"organizationAdmin": true',
		);
	},
});

export const FirstAdministrator = meta.story({
	args: {
		state: loaded([
			{
				id: 21,
				occurredAt: daysBefore(2),
				eventType: "FIRST_ADMIN_ASSIGNED",
				result: "SUCCESS",
				elevatedViaInstanceAdmin: false,
				actingAccountId: 42,
				details: '{"organizationId":17,"created":true}',
			},
			{
				id: 22,
				occurredAt: daysBefore(2),
				eventType: "ORGANIZATION_CREATED",
				result: "SUCCESS",
				elevatedViaInstanceAdmin: false,
			},
		]),
	},
	play: async ({ canvas }) => {
		canvas.getByText("Organization created");
		await userEvent.click(
			canvas.getByRole("button", { name: /View details for First administrator assigned/u }),
		);
		const detail = within(
			await screen.findByRole("dialog", { name: "First administrator assigned" }),
		);
		await expectSettledVisible(detail.getByText("Raw data"));
		const data = detail.getByText("Raw data").nextElementSibling;
		await expect(data).toHaveTextContent('"organizationId": 17');
		await expect(data).toHaveTextContent('"created": true');
	},
});

export const ReviewsSettingRefused = meta.story({
	args: {
		state: loaded([
			{
				id: 23,
				occurredAt: daysBefore(1),
				eventType: "CONNECTION_CONVERSATIONS",
				result: "FAILURE",
				elevatedViaInstanceAdmin: false,
				accountId: 7,
				actingAccountId: 7,
				workspaceId: 12,
				failureReason: "step_up_required",
			},
		]),
	},
	play: async ({ canvas }) => {
		await userEvent.click(
			canvas.getByRole("button", {
				name: /View details for Conversations of a connection, change refused/u,
			}),
		);
		const detail = within(
			await screen.findByRole("dialog", { name: "Conversations of a connection, change refused" }),
		);
		await expectSettledVisible(detail.getByText("step_up_required"));
	},
});

export const IntegrationAppSettings = meta.story({
	args: {
		state: loaded([
			{
				id: 25,
				occurredAt: minutesBefore(15),
				eventType: "INTEGRATION_APP_CHANGED",
				result: "SUCCESS",
				elevatedViaInstanceAdmin: false,
				accountId: 7,
				workspaceId: 12,
			},
			{
				id: 24,
				occurredAt: minutesBefore(18),
				eventType: "INTEGRATION_APP_CHANGED",
				result: "FAILURE",
				elevatedViaInstanceAdmin: false,
				accountId: 7,
				workspaceId: 12,
				failureReason: "step_up_required",
			},
		]),
	},
	play: async ({ canvas }) => {
		canvas.getByText("Integration app settings changed");
		canvas.getByText("Integration app change refused");
	},
});

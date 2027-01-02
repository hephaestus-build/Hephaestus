import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { AdminAccountView } from "@/api/types.gen";
import { expectTablePlaceholders } from "@/stories/loading-more";

import { AdminUsersTable } from "./AdminUsersTable";

const admin: AdminAccountView = {
	id: 1,
	displayName: "Ada Admin",
	primaryEmail: "ada@example.com",
	organizationAdmin: false,
	appRole: "APP_ADMIN",
	status: "ACTIVE",
};
const user: AdminAccountView = {
	id: 2,
	displayName: "Bob User",
	primaryEmail: "bob@example.com",
	organizationAdmin: false,
	appRole: "USER",
	status: "ACTIVE",
};
const blocked: AdminAccountView = {
	id: 3,
	displayName: "Carol Blocked",
	primaryEmail: "carol@example.com",
	organizationAdmin: false,
	appRole: "USER",
	status: "BLOCKED",
};
const unclaimed: AdminAccountView = {
	id: 4,
	displayName: "Dana Unclaimed",
	organizationAdmin: false,
	appRole: "USER",
	status: "UNCLAIMED",
};

const ready = { status: "ready" as const, hasMore: false, isLoadingMore: false, onLoadMore: fn() };

const meta = preview.meta({
	component: AdminUsersTable,
	parameters: { layout: "padded" },
	args: {
		users: [admin, user, blocked, unclaimed],
		state: ready,
		hasSearch: false,
		totalLoaded: 4,
		currentUserId: 1,
		onChangeRole: fn(),
		onForceSignOut: fn(),
		onChangeStatus: fn(),
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await canvas.findByText("Ada Admin");
		// The name identifies the row, so it comes first. The ID is a detail for support.
		await expect(canvas.getAllByRole("columnheader").map((header) => header.textContent)).toEqual([
			"Name",
			"Email",
			"Role",
			"Status",
			"ID",
			"Actions",
		]);
		// Roles and statuses in words, never the constants the wire carries.
		canvas.getByText("Instance admin");
		await expect(canvas.getAllByText("User")).toHaveLength(3);
		canvas.getByText("Blocked");
		canvas.getByText("Unclaimed");
		await expect(
			canvas.queryByText(/^(?:APP_ADMIN|USER|ACTIVE|BLOCKED|UNCLAIMED)$/u),
		).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Actions for Ada Admin" }));
		// `DropdownMenuItem` styles a disabled item with pointer-events:none, so the guard is asserted rather than clicked.
		const revokeSelf = await screen.findByRole("menuitem", {
			name: /cannot revoke your own instance admin role/iu,
		});
		await expect(revokeSelf).toHaveAttribute("data-disabled");
		// An admin never blocks themselves.
		await expect(screen.queryByRole("menuitem", { name: "Block account" })).not.toBeInTheDocument();
	},
});

export const OrganizationAdmin = meta.story({
	args: { onChangeRole: undefined, currentUserId: 2 },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Actions for Ada Admin" }));
		await expect(await screen.findByRole("menuitem", { name: "Force sign out" })).toBeVisible();
		await expect(
			screen.queryByRole("menuitem", { name: /instance admin|organization admin|Block account/iu }),
		).not.toBeInTheDocument();
	},
});
export const BlockAnActiveAccount = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Actions for Bob User" }));
		await expect(
			screen.queryByRole("menuitem", { name: "Unblock account" }),
		).not.toBeInTheDocument();
		await userEvent.click(await screen.findByRole("menuitem", { name: "Block account" }));
		await expect(args.onChangeStatus).toHaveBeenCalledWith(user);
	},
});

export const UnblockABlockedAccount = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Actions for Carol Blocked" }));
		await expect(screen.queryByRole("menuitem", { name: "Block account" })).not.toBeInTheDocument();
		await userEvent.click(await screen.findByRole("menuitem", { name: "Unblock account" }));
		await expect(args.onChangeStatus).toHaveBeenCalledWith(blocked);
	},
});

/** A restore can leave an account without a name until the person signs in. */
export const NoName = meta.story({
	args: { users: [admin, { ...unclaimed, displayName: "" }], totalLoaded: 2 },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Actions for account 4" }));
		await expect(within(await screen.findByRole("menu")).getByText("account 4")).toBeVisible();
	},
});

/** Acting on another account fires the role-change callback. */
export const ChangeAnotherUsersRole = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Actions for Bob User" }));
		await userEvent.click(await screen.findByRole("menuitem", { name: "Grant instance admin" }));
		await expect(args.onChangeRole).toHaveBeenCalledWith(user, "instance");
	},
});

/**
 * Placeholder rows under the real header, one cell per column, in the busy table — not an empty
 * state and not a "0 accounts" count before the first page is in.
 */
export const Loading = meta.story({
	args: { users: [], totalLoaded: 0, state: { status: "loading" } },
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "Accounts" });
		await expect(table).toHaveAttribute("aria-busy", "true");
		const headers = within(table).getAllByRole("columnheader");
		await expect(headers).toHaveLength(6);
		await expect(within(table).getAllByRole("row")).toHaveLength(1);
		const bodyRows = table.querySelectorAll("tbody tr");
		await expect(bodyRows).toHaveLength(5);
		for (const row of bodyRows) {
			await expect(row.querySelectorAll("td")).toHaveLength(headers.length);
		}
		await expect(canvas.queryByText("No accounts yet")).not.toBeInTheDocument();
		await expect(canvas.queryByText(/^Showing /u)).not.toBeInTheDocument();
	},
});

export const Empty = meta.story({
	args: { users: [], totalLoaded: 0 },
	play: async ({ canvas }) => {
		canvas.getByText("No accounts yet");
	},
});

/** Empty because a search matched nothing — copy nudges adjusting the term. */
export const EmptySearch = meta.story({
	args: { users: [], hasSearch: true, totalLoaded: 3 },
	play: async ({ canvas }) => {
		canvas.getByText(/try a different search/iu);
	},
});

/** The first read failed in an outage: it says so and offers Retry, with no table or count. */
export const ErrorState = meta.story({
	args: {
		users: [],
		state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		canvas.getByText("We could not load accounts");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(canvas.queryByRole("table")).not.toBeInTheDocument();
		await expect(canvas.queryByText(/^Showing /u)).not.toBeInTheDocument();
	},
});

export const ErrorRetrying = meta.story({
	args: {
		users: [],
		state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: true },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** A refused read says so and offers no retry that would be refused again. */
export const Refused = meta.story({
	args: {
		users: [],
		state: { status: "error", error: { status: 403 }, onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		canvas.getByText("You do not have access to accounts");
		await expect(canvas.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
		await expect(canvas.queryByText(/reload the page/iu)).not.toBeInTheDocument();
		await expect(canvas.queryByRole("table")).not.toBeInTheDocument();
	},
});

/** More pages available — the "Show more accounts" control is offered. */
export const HasMore = meta.story({
	args: { state: { ...ready, hasMore: true } },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show more accounts" }));
		await expect(args.state.status === "ready" && args.state.onLoadMore).toHaveBeenCalled();
	},
});

/** The next page's placeholder rows continue the table in its own columns while it is busy. */
export const LoadingMore = meta.story({
	args: { state: { ...ready, hasMore: true, isLoadingMore: true } },
	play: async ({ canvas }) => {
		await expectTablePlaceholders(canvas.getByRole("table", { name: "Accounts" }));
		await expect(canvas.getByRole("button", { name: "Loading…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** A search reads every page before it says nothing matched. */
export const Searching = meta.story({
	args: { users: [], hasSearch: true, state: { ...ready, hasMore: true, isLoadingMore: true } },
	play: async ({ canvas }) => {
		canvas.getByText("Searching all accounts…");
		await expect(canvas.queryByText("No accounts found")).not.toBeInTheDocument();
		// The one row says the search reads on; no placeholder rows stand under it.
		const table = canvas.getByRole("table", { name: "Accounts" });
		await expect(table).toHaveAttribute("aria-busy", "true");
		await expect(table.querySelector("[data-loading-row]")).toBeNull();
	},
});

/**
 * The next page failed during a search: the loaded matches stay, the warning says the search is
 * incomplete, and its Retry is the only way to ask again.
 */
export const SearchIncomplete = meta.story({
	args: {
		users: [admin],
		hasSearch: true,
		totalLoaded: 25,
		state: { ...ready, hasMore: true, loadMoreError: { status: 503 } },
	},
	play: async ({ canvas }) => {
		canvas.getByText("Ada Admin");
		canvas.getByText("Showing 1 of 25 loaded accounts");
		canvas.getByText("Search results may be incomplete");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(
			canvas.queryByRole("button", { name: "Show more accounts" }),
		).not.toBeInTheDocument();
	},
});

/** No loaded user matched and the rest did not load, so the empty state does not claim a result. */
export const SearchIncompleteEmpty = meta.story({
	args: {
		users: [],
		hasSearch: true,
		totalLoaded: 25,
		state: { ...ready, hasMore: true, loadMoreError: { status: 503 } },
	},
	play: async ({ canvas }) => {
		canvas.getByText("No matches among the loaded accounts");
		canvas.getByText(/search did not include them/iu);
		await expect(canvas.queryByText("No accounts found")).not.toBeInTheDocument();
		await expect(canvas.queryByText("Searching all accounts…")).not.toBeInTheDocument();
		await expect(canvas.queryByText(/try a different search/iu)).not.toBeInTheDocument();
	},
});

/** A failed refresh keeps the loaded users and says they may be out of date. */
export const RefreshFailed = meta.story({
	args: {
		state: { ...ready, refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() } },
	},
	play: async ({ canvas }) => {
		canvas.getByText("These accounts may be out of date");
		canvas.getByText("Ada Admin");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});

export const RefreshRetrying = meta.story({
	args: {
		state: { ...ready, refreshFailure: { error: { status: 503 }, pending: true, onRetry: fn() } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const GrantOrganizationAdmin = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Actions for Bob User" }));
		await userEvent.click(
			await screen.findByRole("menuitem", { name: "Grant organization admin" }),
		);
		await expect(args.onChangeRole).toHaveBeenCalledWith(user, "organization");
	},
});

const manager = { ...user, organizationAdmin: true };
export const RevokeOrganizationAdmin = meta.story({
	args: { users: [manager, { ...admin, organizationAdmin: true }], totalLoaded: 2 },
	play: async ({ args, canvas }) => {
		await expect(canvas.getAllByText("Organization admin")).toHaveLength(2);
		canvas.getByText("Instance admin");
		await userEvent.click(canvas.getByRole("button", { name: "Actions for Bob User" }));
		await screen.findByRole("menuitem", { name: "Grant instance admin" });
		await expect(screen.queryByRole("menuitem", { name: "Block account" })).not.toBeInTheDocument();
		await userEvent.click(screen.getByRole("menuitem", { name: "Revoke organization admin" }));
		await expect(args.onChangeRole).toHaveBeenCalledWith(manager, "organization");
	},
});

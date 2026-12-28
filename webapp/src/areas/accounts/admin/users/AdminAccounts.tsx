import { type ReactElement, useDeferredValue } from "react";
import type { AdminAccountView } from "@/api/types.gen";
import { accountStatusLabel } from "@/components/patterns/access/account-status";
import { FilterToggle } from "@/components/patterns/results/FilterToggle";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { SearchInput } from "@/components/ui/input-group";
import { formatNumber } from "@/lib/numbers";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";
import { APP_ROLE_LABELS } from "./account-labels";
import type { AccountSearch } from "./account-search";
import { AdminUsersTable, type AdminUsersTableProps } from "./AdminUsersTable";

const groups = [
	{ value: "all", label: "All", matches: () => true },
	{
		value: "admins",
		label: "Instance admins",
		matches: (user: AdminAccountView) => user.appRole === "APP_ADMIN",
	},
	{
		value: "blocked",
		label: "Blocked",
		matches: (user: AdminAccountView) => user.status === "BLOCKED",
	},
] as const;

export function AdminAccounts({
	state,
	search,
	onSearchChange,
	currentUserId,
	actions,
	manage,
}: {
	state: PagedListState<AdminAccountView>;
	search: AccountSearch;
	onSearchChange: (search: AccountSearch) => void;
	currentUserId: AdminUsersTableProps["currentUserId"];
	actions?: AdminUsersTableProps["actions"];
	manage?: ReactElement;
}) {
	const term = useDeferredValue(search.q ?? "")
		.trim()
		.toLowerCase();
	const loaded = state.status === "ready" ? state.rows : [];
	const complete =
		state.status === "ready" &&
		!state.hasMore &&
		!state.isLoadingMore &&
		state.isRefreshing !== true &&
		state.refreshFailure === undefined &&
		state.loadMoreError === undefined &&
		state.total === loaded.length;
	const matches =
		term === ""
			? loaded
			: loaded.filter((user) =>
					[
						user.displayName,
						user.primaryEmail,
						APP_ROLE_LABELS[user.appRole],
						accountStatusLabel(user.status),
						String(user.id ?? ""),
					].some((field) => field?.toLowerCase().includes(term) === true),
				);
	const selected = groups.find((group) => group.value === search.group);
	const users = selected ? matches.filter(selected.matches) : matches;
	return (
		<div className="grid min-w-0 grid-cols-1 gap-4">
			<FilterToolbar
				hasFilter={Boolean(search.q) || search.group !== undefined}
				onReset={() => onSearchChange({})}
				actions={manage}
			>
				<SearchInput
					className="w-full sm:max-w-72"
					aria-label="Search users"
					placeholder="Name, email, ID, role, or status"
					maxLength={200}
					value={search.q ?? ""}
					onValueChange={(q) => onSearchChange({ ...search, q: q || undefined })}
				/>
				<FilterToggle
					label="Accounts"
					options={groups.map((group) => ({
						value: group.value,
						label: complete
							? `${group.label} ${formatNumber(matches.filter(group.matches).length)}`
							: group.label,
					}))}
					value={search.group ?? "all"}
					onChange={(value) =>
						onSearchChange({ ...search, group: value === "all" ? undefined : value })
					}
				/>
			</FilterToolbar>
			<AdminUsersTable
				state={state}
				currentUserId={currentUserId}
				users={users}
				hasSearch={term !== "" || selected !== undefined}
				totalLoaded={loaded.length}
				actions={actions}
			/>
		</div>
	);
}

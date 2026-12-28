import { Ban, LogOut, MoreHorizontal, UserCheck, UserCog, Users } from "lucide-react";
import type { AdminAccountView } from "@/api/types.gen";
import { accountStatusLabel } from "@/components/patterns/access/account-status";
import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuLabel,
	DropdownMenuSeparator,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { Spinner } from "@/components/ui/spinner";
import {
	TableSkeleton,
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

import { accountName, APP_ROLE_LABELS, type AppRole } from "./account-labels";

export interface AdminUsersTableProps {
	users: AdminAccountView[];
	state: PanelState<MorePages>;
	/** Whether a search term is currently narrowing the visible rows. */
	hasSearch: boolean;
	/** Total rows loaded from the server (before client-side search filtering). */
	totalLoaded: number;
	/** Id of the signed-in admin, who cannot revoke their own admin role. Undefined until loaded. */
	currentUserId: number | undefined;
	actions?: {
		onChangeRole: (user: AdminAccountView) => void;
		onForceSignOut: (user: AdminAccountView) => void;
		/** Asks to block an active account or to unblock a blocked one. */
		onChangeStatus: (user: AdminAccountView) => void;
	};
}

const SKELETON_COLUMNS = ["w-32", "w-24", "w-16", "w-44", "w-8"];

function changeRoleLabel(isSelfAdmin: boolean, appRole: AppRole) {
	if (isSelfAdmin) {
		return "You cannot revoke your own instance admin role";
	}
	return appRole === "APP_ADMIN" ? "Revoke instance admin" : "Grant instance admin";
}

// Shown once loading has stopped, so a search with pages left unread has not searched them all.
function emptyTitle(hasSearch: boolean, hasMore: boolean) {
	if (!hasSearch) {
		return "No users yet";
	}
	return hasMore ? "No matches among the loaded users" : "No users found";
}

/** Find an account and change its role, block it or sign it out. Search includes later pages as they load. A failed request keeps the matches already loaded. */
export function AdminUsersTable({ totalLoaded, state, ...rows }: AdminUsersTableProps) {
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load users" {...state} />;
	}
	const { users, hasSearch } = rows;
	const columns = rows.actions ? [...SKELETON_COLUMNS, null] : SKELETON_COLUMNS;
	const loading = state.status === "loading";
	// With no row shown, a search that reads on says so in the table's one row instead.
	const loadingMore = state.status === "ready" && state.isLoadingMore && users.length > 0;
	return (
		<div className="min-w-0 space-y-4">
			{!loading && state.refreshFailure !== undefined && (
				<QueryErrorAlert title="These users may be out of date" {...state.refreshFailure} />
			)}
			<Table aria-label="Application users" aria-busy={loading || state.isLoadingMore || undefined}>
				<TableHeader>
					<TableRow>
						<TableHead scope="col" className="sticky start-0 z-10 bg-background">
							Person
						</TableHead>
						<TableHead scope="col">Role</TableHead>
						<TableHead scope="col">Status</TableHead>
						<TableHead scope="col">Email</TableHead>
						<TableHead scope="col" numeric>
							Account ID
						</TableHead>
						{rows.actions && (
							<TableHead scope="col" className="text-end">
								<span className="sr-only">Actions</span>
							</TableHead>
						)}
					</TableRow>
				</TableHeader>
				{loading ? (
					<TableSkeleton columns={columns} />
				) : (
					<TableBody>
						<UserRows {...rows} state={state} />
					</TableBody>
				)}
				{loadingMore && <TableSkeleton columns={columns} rows={LOADING_MORE_ROWS} continues />}
			</Table>

			<p className="text-sm text-muted-foreground" aria-live="polite">
				{/* No count until the first page is in: "0 users" while loading would read as a result. */}
				{!loading && (
					<>
						Showing {formatNumber(users.length)}
						{hasSearch ? ` of ${formatNumber(totalLoaded)} loaded` : ""}{" "}
						{(hasSearch ? totalLoaded : users.length) === 1 ? "user" : "users"}
					</>
				)}
			</p>
			{!loading && (
				<LoadMore
					{...state}
					loadOnPress
					items="more users"
					failedTitle={hasSearch ? "Search results may be incomplete" : undefined}
				/>
			)}
		</div>
	);
}

function UserRows({
	users,
	hasSearch,
	currentUserId,
	state,
	actions,
}: Omit<AdminUsersTableProps, "totalLoaded" | "state"> & { state: MorePages }) {
	const { hasMore, isLoadingMore, loadMoreError, refreshFailure } = state;
	if (users.length === 0) {
		const searchHint = hasMore
			? "Some users did not load, so the search did not include them."
			: "Try a different search or reset the filters.";
		// A failed read stops the search from loading more, so it must not keep promising results.
		const stopped = loadMoreError !== undefined || refreshFailure !== undefined;
		return (
			<TableRow variant="static">
				<TableCell
					colSpan={SKELETON_COLUMNS.length + Number(actions !== undefined)}
					className="h-32 whitespace-normal"
				>
					{hasSearch && (isLoadingMore || (hasMore && !stopped)) ? (
						// Search filters loaded rows client-side, and the page is still loading more —
						// don't claim "no users" before every page is in (avoids a false negative).
						<div className="flex flex-col items-center justify-center gap-2">
							<Spinner aria-hidden />
							<p className="text-sm text-muted-foreground">Searching all users…</p>
						</div>
					) : (
						<EmptyState
							variant="plain"
							icon={<Users aria-hidden />}
							title={emptyTitle(hasSearch, hasMore)}
							description={hasSearch ? searchHint : undefined}
						/>
					)}
				</TableCell>
			</TableRow>
		);
	}
	return users.map((user) => {
		const isSelf = user.id != null && user.id === currentUserId;
		// You can't revoke your own admin — it would lock you out of /admin with no
		// in-app recovery (the server rejects it too; this just hides the footgun).
		const isSelfAdmin = isSelf && user.appRole === "APP_ADMIN";
		const name = accountName(user);
		return (
			<TableRow key={user.id ?? user.primaryEmail} variant={actions ? "default" : "static"}>
				<TableHead
					scope="row"
					variant="body"
					className="sticky start-0 z-10 max-w-[min(15rem,42vw)] min-w-28 bg-background align-middle wrap-anywhere whitespace-normal"
				>
					{name}
					{isSelf && <span className="ms-2 text-xs font-normal text-muted-foreground">You</span>}
				</TableHead>
				<TableCell>{APP_ROLE_LABELS[user.appRole]}</TableCell>
				<TableCell>{accountStatusLabel(user.status)}</TableCell>
				<TableCell className="text-muted-foreground">{user.primaryEmail ?? "—"}</TableCell>
				<TableCell numeric>{user.id ?? "—"}</TableCell>
				{actions && (
					<TableCell className="text-end">
						<DropdownMenu>
							<DropdownMenuTrigger
								render={
									<Button variant="quiet" size="icon-sm" aria-label={`Actions for ${name}`} />
								}
							>
								<MoreHorizontal className="size-4" />
							</DropdownMenuTrigger>
							<DropdownMenuContent align="end">
								<DropdownMenuGroup>
									<DropdownMenuLabel className="max-w-64 wrap-anywhere">{name}</DropdownMenuLabel>
									<DropdownMenuItem
										disabled={isSelfAdmin}
										onSelect={() => {
											if (!isSelfAdmin) {
												actions.onChangeRole(user);
											}
										}}
									>
										<UserCog className="size-4" />
										{changeRoleLabel(isSelfAdmin, user.appRole)}
									</DropdownMenuItem>
									<DropdownMenuSeparator />
									<DropdownMenuItem
										variant="destructive"
										onSelect={() => actions.onForceSignOut(user)}
									>
										<LogOut className="size-4" />
										Force sign out
									</DropdownMenuItem>
									{/* An admin never blocks themselves, so the action is hidden, not disabled. */}
									{user.status === "ACTIVE" && !isSelf && (
										<DropdownMenuItem
											variant="destructive"
											onSelect={() => actions.onChangeStatus(user)}
										>
											<Ban className="size-4" />
											Block account
										</DropdownMenuItem>
									)}
									{user.status === "BLOCKED" && (
										<DropdownMenuItem onSelect={() => actions.onChangeStatus(user)}>
											<UserCheck className="size-4" />
											Unblock account
										</DropdownMenuItem>
									)}
								</DropdownMenuGroup>
							</DropdownMenuContent>
						</DropdownMenu>
					</TableCell>
				)}
			</TableRow>
		);
	});
}

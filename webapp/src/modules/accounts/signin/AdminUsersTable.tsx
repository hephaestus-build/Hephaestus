import { Ban, LogOut, MoreHorizontal, UserCheck, UserCog, Users } from "lucide-react";
import type { AdminAccountView } from "@/api/types.gen";
import { accountStatusLabel } from "@/components/patterns/access/account-status";
import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Badge } from "@/components/ui/badge";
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
import type { PanelState } from "@/lib/panel-state";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

import {
	accountName,
	APP_ROLE_LABELS,
	type AppRole,
	type AdminScope,
	roleAction,
} from "./account-labels";

export interface AdminUsersTableProps {
	users: AdminAccountView[];
	state: PanelState<MorePages>;
	/** Whether a search term is currently narrowing the visible rows. */
	hasSearch: boolean;
	/** Total rows loaded from the server (before client-side search filtering). */
	totalLoaded: number;
	/** Id of the signed-in admin, who cannot revoke their own admin role. Undefined until loaded. */
	currentUserId: number | undefined;
	onChangeRole?: (user: AdminAccountView, scope: AdminScope) => void;
	onForceSignOut: (user: AdminAccountView) => void;
	/** Asks to block an active account or to unblock a blocked one. */
	onChangeStatus: (user: AdminAccountView) => void;
}

const COLUMN_COUNT = 6;

/** ID, name, email, role, status, and the action slot, which has nothing to promise. */
const SKELETON_COLUMNS = ["w-32", "w-44", "w-24", "w-16", "w-8", null];

function roleBadgeVariant(appRole: AppRole) {
	return appRole === "APP_ADMIN" ? "default" : "secondary";
}

function statusBadgeVariant(status: AdminAccountView["status"]) {
	if (status === "ACTIVE") {
		return "secondary";
	}
	return status === "UNCLAIMED" ? "outline" : "destructive";
}

function changeRoleLabel(isSelfAdmin: boolean, appRole: AppRole) {
	if (isSelfAdmin) {
		return "You cannot revoke your own instance admin role";
	}
	return roleAction("instance", appRole !== "APP_ADMIN");
}

// Shown once loading has stopped, so a search with pages left unread has not searched them all.
function emptyTitle(hasSearch: boolean, hasMore: boolean) {
	if (!hasSearch) {
		return "No accounts yet";
	}
	return hasMore ? "No matches among the loaded accounts" : "No accounts found";
}

/** Find an account and change its role, block it or sign it out. Search includes later pages as they load. A failed request keeps the matches already loaded. */
export function AdminUsersTable({ totalLoaded, state, ...rows }: AdminUsersTableProps) {
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load accounts" {...state} />;
	}
	const { users, hasSearch } = rows;
	const loading = state.status === "loading";
	// With no row shown, a search that reads on says so in the table's one row instead.
	const loadingMore = state.status === "ready" && state.isLoadingMore && users.length > 0;
	return (
		<div className="space-y-4">
			{!loading && state.refreshFailure !== undefined && (
				<QueryErrorAlert title="These accounts may be out of date" {...state.refreshFailure} />
			)}
			<Table bordered aria-label="Accounts" aria-busy={loading || state.isLoadingMore || undefined}>
				<TableHeader>
					<TableRow>
						<TableHead scope="col">Name</TableHead>
						<TableHead scope="col">Email</TableHead>
						<TableHead scope="col">Role</TableHead>
						<TableHead scope="col">Status</TableHead>
						<TableHead scope="col">ID</TableHead>
						<TableHead scope="col" className="text-end">
							<span className="sr-only">Actions</span>
						</TableHead>
					</TableRow>
				</TableHeader>
				{loading ? (
					<TableSkeleton columns={SKELETON_COLUMNS} />
				) : (
					<TableBody>
						<UserRows {...rows} state={state} />
					</TableBody>
				)}
				{loadingMore && (
					<TableSkeleton columns={SKELETON_COLUMNS} rows={LOADING_MORE_ROWS} continues />
				)}
			</Table>

			<p className="text-sm text-muted-foreground" aria-live="polite">
				{/* No count until the first page is in: "0 accounts" while loading would read as a result. */}
				{!loading && (
					<>
						Showing {users.length}
						{hasSearch ? ` of ${totalLoaded} loaded` : ""}{" "}
						{(hasSearch ? totalLoaded : users.length) === 1 ? "account" : "accounts"}
					</>
				)}
			</p>
			{!loading && (
				<LoadMore
					{...state}
					loadOnPress
					items="more accounts"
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
	onChangeRole,
	onForceSignOut,
	onChangeStatus,
}: Omit<AdminUsersTableProps, "totalLoaded" | "state"> & { state: MorePages }) {
	const { hasMore, isLoadingMore, loadMoreError, refreshFailure } = state;
	if (users.length === 0) {
		const searchHint = hasMore
			? "Some accounts did not load, so the search did not include them."
			: "Try a different search.";
		// A failed read stops the search from loading more, so it must not keep promising results.
		const stopped = loadMoreError !== undefined || refreshFailure !== undefined;
		return (
			<TableRow variant="static">
				<TableCell colSpan={COLUMN_COUNT} className="h-32 whitespace-normal">
					{hasSearch && (isLoadingMore || (hasMore && !stopped)) ? (
						// Search filters loaded rows client-side, and the page is still loading more —
						// don't claim "no accounts" before every page is in (avoids a false negative).
						<div className="flex flex-col items-center justify-center gap-2">
							<Spinner aria-hidden />
							<p className="text-sm text-muted-foreground">Searching all accounts…</p>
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
			<TableRow key={user.id ?? user.primaryEmail}>
				<TableHead
					scope="row"
					variant="body"
					className="max-w-60 min-w-32 align-middle wrap-anywhere"
				>
					{name}
				</TableHead>
				<TableCell className="text-muted-foreground">{user.primaryEmail ?? "—"}</TableCell>
				<TableCell>
					<div className="flex flex-wrap gap-1">
						{(!user.organizationAdmin || user.appRole === "APP_ADMIN") && (
							<Badge variant={roleBadgeVariant(user.appRole)}>
								{APP_ROLE_LABELS[user.appRole]}
							</Badge>
						)}
						{user.organizationAdmin && <Badge>Organization admin</Badge>}
					</div>
				</TableCell>
				<TableCell>
					<Badge variant={statusBadgeVariant(user.status)}>{accountStatusLabel(user.status)}</Badge>
				</TableCell>
				<TableCell className="font-mono text-xs text-muted-foreground">{user.id ?? "—"}</TableCell>
				<TableCell className="text-end">
					<DropdownMenu>
						<DropdownMenuTrigger
							render={<Button variant="quiet" size="icon-sm" aria-label={`Actions for ${name}`} />}
						>
							<MoreHorizontal className="size-4" />
						</DropdownMenuTrigger>
						<DropdownMenuContent align="end">
							<DropdownMenuGroup>
								<DropdownMenuLabel className="max-w-64 wrap-anywhere">{name}</DropdownMenuLabel>
								{onChangeRole && (
									<>
										{(user.status === "ACTIVE" || user.organizationAdmin) && (
											<DropdownMenuItem onSelect={() => onChangeRole(user, "organization")}>
												<UserCog className="size-4" />
												{roleAction("organization", !user.organizationAdmin)}
											</DropdownMenuItem>
										)}
										<DropdownMenuItem
											disabled={isSelfAdmin}
											onSelect={() => {
												if (!isSelfAdmin) {
													onChangeRole(user, "instance");
												}
											}}
										>
											<UserCog className="size-4" />
											{changeRoleLabel(isSelfAdmin, user.appRole)}
										</DropdownMenuItem>
										<DropdownMenuSeparator />
									</>
								)}
								<DropdownMenuItem variant="destructive" onSelect={() => onForceSignOut(user)}>
									<LogOut className="size-4" />
									Force sign out
								</DropdownMenuItem>
								{/* An admin never blocks themselves, so the action is hidden, not disabled. */}
								{user.status === "ACTIVE" &&
									!isSelf &&
									!user.organizationAdmin &&
									user.appRole !== "APP_ADMIN" && (
										<DropdownMenuItem variant="destructive" onSelect={() => onChangeStatus(user)}>
											<Ban className="size-4" />
											Block account
										</DropdownMenuItem>
									)}
								{user.status === "BLOCKED" && (
									<DropdownMenuItem onSelect={() => onChangeStatus(user)}>
										<UserCheck className="size-4" />
										Unblock account
									</DropdownMenuItem>
								)}
							</DropdownMenuGroup>
						</DropdownMenuContent>
					</DropdownMenu>
				</TableCell>
			</TableRow>
		);
	});
}

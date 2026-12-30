import {
	type ColumnVisibilityState,
	createColumnHelper,
	functionalUpdate,
	type SortingState,
	useTable,
} from "@tanstack/react-table";
import {
	ChevronDown,
	EyeIcon,
	EyeOffIcon,
	Filter,
	MoreHorizontal,
	UserMinus,
	UserPlus,
	Users,
} from "lucide-react";
// oxlint-disable-next-line no-restricted-imports -- TanStack Table keys its caches on identity, which the compiler memoises as an optimisation rather than promises; each `useMemo` below says what breaks without it.
import { type ReactElement, useMemo, useRef, useState } from "react";
import { refKey, referenceScope, describeText } from "@/integrations/items/ladder";
import { isVisibleReference } from "@/lib/item-reference";
import { useSpinDelay } from "@/lib/use-spin-delay";

import type { TeamInfo } from "@/api/types.gen";
import {
	ACCOUNT_STATUS_LABELS,
	accountStatusLabel,
} from "@/components/patterns/access/account-status";
import {
	type DataTableFeatures,
	dataTableFeatures,
} from "@/components/patterns/results/data-table";
import { DataTableHeader, DataTableCells } from "@/components/patterns/results/DataTableHeader";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuCheckboxItem,
	DropdownMenuContent,
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { SearchInput } from "@/components/ui/input-group";
import { Label } from "@/components/ui/label";
import { Pagination, type PaginationLinks } from "@/components/ui/pagination";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { TableSkeleton, Table, TableBody, TableCell, TableRow } from "@/components/ui/table";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/sentence";
import { formatDate } from "@/lib/dates";
import type { LoadState } from "@/lib/panel-state";

import { hasText } from "@/lib/text";
import {
	hasMinimumWorkspaceRole,
	WORKSPACE_ROLE_LABELS,
	type WorkspaceRole,
} from "@/lib/workspace-roles";

import { PendingMembers, useMemberPending } from "./pending-members";
import type { WorkspaceMemberRow } from "./workspace-members";

const columnHelper = createColumnHelper<DataTableFeatures, WorkspaceMemberRow>();

const ALL_ROLES: readonly WorkspaceRole[] = ["OWNER", "ADMIN", "MEMBER"];

/** The width each column's placeholder promises, by column id; a column the reader hid has none. */
const SKELETON_WIDTHS: Record<string, string> = {
	name: "w-32",
	username: "w-24",
	account: "w-16",
	role: "w-20",
	joined: "w-20",
	"review scope": "w-16",
	visibility: "w-6",
	actions: "w-6",
};

interface WorkspaceMembersTableProps {
	members: WorkspaceMemberRow[];
	rowCount: number;
	teams: TeamInfo[];
	loading?: boolean;
	/**
	 * Previous rows stay readable while the next answer loads. Hide their count until it arrives,
	 * and announce a wait only if it lasts longer than a second.
	 */
	updating?: boolean;
	onToggleHidden?: (accountId: string, hidden: boolean) => void;
	/**
	 * Present for an admin, who can give a member another workspace role. `trigger` is the row's Role
	 * menu, where focus returns after a confirmation that the change asks for.
	 */
	onRoleChange?: (member: WorkspaceMemberRow, role: WorkspaceRole, trigger: HTMLElement) => void;
	/**
	 * The roles the reader may give and take. Only an owner manages owners, so for an admin an
	 * owner's row is read-only and Owner is not offered.
	 */
	assignableRoles?: readonly WorkspaceRole[];
	/** Only a connected roster can set roles at the next sync. */
	hasRoster?: boolean;
	/**
	 * Present for an admin. Lets the roster set a role that someone set in Hephaestus; the role
	 * changes at the next sync.
	 */
	onFollowProvider?: (member: WorkspaceMemberRow) => void;
	/** The member whose role is about to follow the roster; only that member's action waits. */
	pendingFollowAccountId?: string;
	/**
	 * Present for a reader who may remove members. The server lets the reader remove exactly the
	 * members whose role they may manage (`assignableRoles`). `trigger` is the row's Actions menu,
	 * where focus returns after the confirmation.
	 */
	onRemove?: (member: WorkspaceMemberRow, trigger: HTMLElement) => void;
	/** Members with a pending role change or removal. Only their rows wait. */
	pendingAccountIds?: ReadonlySet<string>;
	/** Adds back a member who left, with the role they had. Offered on the rows the reader manages. */
	onAddBack?: (member: WorkspaceMemberRow, trigger: HTMLElement) => void;
	/** The reader's own account. Their own row offers no removal: leaving locks them out of this page. */
	readerAccountId?: string;
	view: WorkspaceMembersTableView;
	onViewChange: (patch: Partial<WorkspaceMembersTableView>) => void;
	pageLinks?: PaginationLinks;
}

export interface WorkspaceMembersTableView {
	q: string;
	team: string;
	sort: "name" | "username";
	desc: boolean;
	page: number;
	size: number;
}

interface MemberRoleSelectProps {
	member: WorkspaceMemberRow;
	items: { value: WorkspaceRole; label: string }[];
	onRoleChange: NonNullable<WorkspaceMembersTableProps["onRoleChange"]>;
}

function MemberRoleSelect({ member, items, onRoleChange }: MemberRoleSelectProps) {
	const trigger = useRef<HTMLButtonElement>(null);
	const { role } = member.membership;
	// A role change must not race the member's removal.
	const pending = useMemberPending(member.membership.account.id);
	return (
		<Select
			value={role}
			items={items}
			disabled={pending}
			onValueChange={(next) => {
				if (next !== null && next !== role && trigger.current !== null) {
					onRoleChange(member, next, trigger.current);
				}
			}}
		>
			<SelectTrigger
				ref={trigger}
				size="sm"
				pending={pending}
				aria-label={`Role of ${member.name}`}
				// A role is a grant: ADR 0170 decision 4 keeps it from page tools.
				data-agent-hidden
			>
				<SelectValue />
			</SelectTrigger>
			<SelectContent aria-label={`Role of ${member.name}`} />
		</Select>
	);
}

interface RoleSourceNoteProps {
	member: WorkspaceMemberRow;
	onFollowProvider?: (member: WorkspaceMemberRow) => void;
	pending: boolean;
}

/** Who set a member's role, and for a role set in Hephaestus, the way back to the roster role. */
function RoleSourceNote({ member, onFollowProvider, pending }: RoleSourceNoteProps) {
	const { role, roleSource } = member.membership;
	if (roleSource === "PROVIDER") {
		return <p className="text-xs text-muted-foreground">From the connected roster</p>;
	}
	return (
		<div className="flex flex-wrap items-center gap-x-2 text-xs text-muted-foreground">
			<span>Set in Hephaestus</span>
			{onFollowProvider && !hasMinimumWorkspaceRole(role, "OWNER") && (
				<Button
					pending={pending}
					variant="link"
					size="inline"
					aria-label={`Use roster role for ${member.name}`}
					// A role is a grant: ADR 0170 decision 4 keeps it from page tools.
					data-agent-hidden
					onClick={() => onFollowProvider(member)}
				>
					Use roster role
				</Button>
			)}
		</div>
	);
}

function roleOptions(roles: readonly WorkspaceRole[]) {
	return roles.map((role) => ({ value: role, label: WORKSPACE_ROLE_LABELS[role] }));
}

type MemberRoleProps = Pick<
	WorkspaceMembersTableProps,
	"onRoleChange" | "hasRoster" | "onFollowProvider" | "pendingFollowAccountId"
> & {
	member: WorkspaceMemberRow;
	assignableRoles: readonly WorkspaceRole[];
};
function MemberRole({
	items,
	member,
	assignableRoles,
	onRoleChange,
	hasRoster,
	onFollowProvider,
	pendingFollowAccountId,
}: MemberRoleProps & { items: MemberRoleSelectProps["items"] }) {
	const { account, role } = member.membership;
	const manages = onRoleChange !== undefined && assignableRoles.includes(role);
	return (
		<div className="space-y-1">
			{manages ? (
				<MemberRoleSelect member={member} items={items} onRoleChange={onRoleChange} />
			) : (
				WORKSPACE_ROLE_LABELS[role]
			)}
			{hasRoster === true && (
				<RoleSourceNote
					member={member}
					onFollowProvider={manages ? onFollowProvider : undefined}
					pending={pendingFollowAccountId === account.id}
				/>
			)}
		</div>
	);
}

export function WorkspaceMemberAccess({
	state,
	member,
	pendingAccountIds,
	...controls
}: Omit<MemberRoleProps & MemberActionsProps, "member"> &
	Pick<WorkspaceMembersTableProps, "pendingAccountIds"> & {
		member?: WorkspaceMemberRow;
		state: LoadState;
	}) {
	if (state.status === "ready" && !member) {
		return null;
	}
	return (
		<section aria-label="Workspace access" className="space-y-2" data-agent-hidden>
			<h2 className="font-semibold">Workspace access</h2>
			{state.status === "loading" && <p role="status">Loading workspace access…</p>}
			{state.status === "error" && (
				<QueryErrorAlert title="Couldn’t load workspace access" {...state} />
			)}
			{state.status === "ready" && member && (
				<PendingMembers value={pendingAccountIds}>
					<div className="flex items-center gap-2">
						<MemberRole
							member={member}
							items={roleOptions(controls.assignableRoles)}
							{...controls}
						/>
						<MemberActions member={member} {...controls} />
					</div>
				</PendingMembers>
			)}
		</section>
	);
}

interface MemberActionsProps {
	readerAccountId?: string;
	assignableRoles: readonly WorkspaceRole[];
	member: WorkspaceMemberRow;
	onRemove?: WorkspaceMembersTableProps["onRemove"];
	onAddBack?: WorkspaceMembersTableProps["onAddBack"];
}

/**
 * Remove for a current member, Add back for one who left. While the change is out, the trigger is a
 * pending button: it does not open, and it stays focusable, so the confirmation dialog can return
 * focus to it. A natively disabled button would drop focus to the page.
 */
function MemberActions({
	member,
	onRemove,
	onAddBack,
	readerAccountId,
	assignableRoles,
}: MemberActionsProps) {
	const trigger = useRef<HTMLButtonElement>(null);
	const pending = useMemberPending(member.membership.account.id);
	const left = member.membership.leftAt !== null;
	const act = left ? onAddBack : onRemove;
	if (
		act === undefined ||
		!assignableRoles.includes(member.membership.role) ||
		member.membership.account.id === readerAccountId
	) {
		return null;
	}
	return (
		<DropdownMenu>
			<DropdownMenuTrigger
				ref={trigger}
				aria-busy={pending || undefined}
				render={
					<Button
						pending={pending}
						variant="ghost"
						size="icon-xs"
						aria-label={`Actions for ${member.name}`}
					/>
				}
			>
				<MoreHorizontal className="size-4" />
			</DropdownMenuTrigger>
			<DropdownMenuContent align="end">
				<DropdownMenuGroup>
					<DropdownMenuItem
						variant={left ? "default" : "destructive"}
						onSelect={() => {
							if (trigger.current !== null) {
								act(member, trigger.current);
							}
						}}
					>
						{left ? <UserPlus className="size-4" /> : <UserMinus className="size-4" />}
						{left ? "Add back to workspace" : "Remove from workspace"}
					</DropdownMenuItem>
				</DropdownMenuGroup>
			</DropdownMenuContent>
		</DropdownMenu>
	);
}

// An unclaimed account has not signed in; it does not indicate a fault.
function AccountStatus({ row }: { row: WorkspaceMemberRow }) {
	const { account, leftAt } = row.membership;
	if (leftAt !== null) {
		return <span className="text-muted-foreground">Left {formatDate(leftAt)}</span>;
	}
	if (account.status === "ACTIVE") {
		return <span className="text-muted-foreground">{ACCOUNT_STATUS_LABELS.ACTIVE}</span>;
	}
	return (
		<Badge variant={account.status === "UNCLAIMED" ? "outline" : "destructive"}>
			{accountStatusLabel(account.status)}
		</Badge>
	);
}

export function WorkspaceMembersTable({
	members,
	rowCount,
	teams,
	loading = false,
	updating = false,
	onToggleHidden,
	onRoleChange,
	assignableRoles = ALL_ROLES,
	hasRoster,
	onFollowProvider,
	pendingFollowAccountId,
	onRemove,
	pendingAccountIds,
	onAddBack,
	readerAccountId,
	view,
	onViewChange,
	pageLinks,
}: WorkspaceMembersTableProps) {
	const showUpdating = useSpinDelay(updating, { delay: 1000, minDuration: 0 });
	const [columnVisibility, setColumnVisibility] = useState<ColumnVisibilityState>({});
	// Identity matters as much as the value: `useTable` republishes controlled state on every render,
	// so a fresh array here writes the sorting atom every time the parent re-renders.
	const sorting = useMemo<SortingState>(
		() => [{ id: view.sort, desc: view.desc }],
		[view.sort, view.desc],
	);

	// TanStack Table caches its column model — and every row model derived from it — against the
	// identity of this array, so a fresh one each render rebuilds all of them.
	const columns = useMemo(() => {
		const roleItems = roleOptions(assignableRoles);
		return columnHelper.columns([
			columnHelper.accessor((row) => row.name, {
				id: "name",
				header: "Name",
				cell: ({ row }) => <div className="font-medium">{row.original.name}</div>,
			}),
			columnHelper.accessor(
				(row) => row.identities.map((identity) => refText(identity)).join(" "),
				{
					id: "username",
					header: "Username",
					cell: ({ row }) => (
						<ul className="min-w-52 space-y-0.5 whitespace-normal">
							{row.original.identities.map((identity, index) => (
								<li key={isVisibleReference(identity) ? refKey(identity) : index}>
									<ItemReference to={identity} level="placed" />
								</li>
							))}
						</ul>
					),
				},
			),
			columnHelper.display({
				id: "account",
				header: () => "Account",
				cell: ({ row }) => <AccountStatus row={row.original} />,
			}),
			columnHelper.display({
				id: "role",
				header: () => "Role",
				cell: ({ row }) => (
					<MemberRole
						items={roleItems}
						member={row.original}
						assignableRoles={assignableRoles}
						onRoleChange={onRoleChange}
						hasRoster={hasRoster}
						onFollowProvider={onFollowProvider}
						pendingFollowAccountId={pendingFollowAccountId}
					/>
				),
			}),
			columnHelper.display({
				id: "joined",
				header: () => "Joined",
				cell: ({ row }) => (
					<span className="text-muted-foreground">
						{formatDate(row.original.membership.joinedAt)}
					</span>
				),
			}),
			columnHelper.display({
				id: "review scope",
				header: () => "Review scope",
				cell: ({ row }) => (
					<span className="text-muted-foreground">
						{row.original.membership.inReviewScope ? "Included" : "Excluded"}
					</span>
				),
			}),
			...(onToggleHidden
				? [
						columnHelper.display({
							id: "visibility",
							// Hiding a row's own controls is not a useful affordance.
							enableHiding: false,
							header: () => "Visible",
							cell: ({ row }) => (
								<Button
									variant="ghost"
									size="icon-xs"
									data-agent-confirm={`Hides or shows ${row.original.name} in workspace activity.`}
									onClick={() =>
										onToggleHidden(
											row.original.membership.account.id,
											!row.original.membership.hidden,
										)
									}
									aria-label={
										row.original.membership.hidden
											? `Show ${row.original.name} in workspace activity`
											: `Hide ${row.original.name} from workspace activity`
									}
								>
									{row.original.membership.hidden ? (
										<EyeOffIcon className="size-4 text-muted-foreground" />
									) : (
										<EyeIcon className="size-4" />
									)}
								</Button>
							),
						}),
					]
				: []),
			...(onRemove || onAddBack
				? [
						columnHelper.display({
							id: "actions",
							enableHiding: false,
							header: () => <span className="sr-only">Actions</span>,
							cell: ({ row }) => (
								<MemberActions
									member={row.original}
									onRemove={onRemove}
									onAddBack={onAddBack}
									readerAccountId={readerAccountId}
									assignableRoles={assignableRoles}
								/>
							),
						}),
					]
				: []),
		]);
	}, [
		onToggleHidden,
		onRoleChange,
		assignableRoles,
		hasRoster,
		onFollowProvider,
		pendingFollowAccountId,
		onRemove,
		onAddBack,
		readerAccountId,
	]);

	const teamReferences = teams.map((team) => team.reference);
	const teamScope = referenceScope(teamReferences);
	const teamFilterItems = [
		{ value: "all", label: "All teams", reference: undefined },
		...teams
			.map((team) => ({
				value: String(team.id),
				label: describeText(team.reference, "named", undefined, teamScope),
				reference: team.reference,
			}))
			.sort((a, b) => a.label.localeCompare(b.label)),
	];
	const selectedTeam = teamFilterItems.find((item) => item.value === view.team)?.reference;
	const pageSizeItems = [10, 20, 30, 40, 50].map((size) => ({
		value: `${size}`,
		label: `${size}`,
	}));

	// Every controlled slice gets its own change handler: v9 republishes `options.state` on each
	// render, so a slice supplied without one is frozen — the table's setter writes it, the next
	// render overwrites it.
	const table = useTable({
		features: dataTableFeatures,
		data: members,
		rowCount,
		manualFiltering: true,
		manualSorting: true,
		manualPagination: true,
		columns,
		autoResetPageIndex: false,
		onSortingChange: (updater) => {
			const [next] = functionalUpdate(updater, sorting);
			onViewChange({
				sort: next?.id === "username" ? "username" : "name",
				desc: next?.desc ?? false,
				page: 0,
			});
		},
		onColumnVisibilityChange: setColumnVisibility,
		onPaginationChange: (updater) => {
			const next = functionalUpdate(updater, { pageIndex: view.page, pageSize: view.size });
			if (next.pageIndex !== view.page || next.pageSize !== view.size) {
				onViewChange({ page: next.pageIndex, size: next.pageSize });
			}
		},
		state: {
			sorting,
			columnVisibility,
			pagination: { pageIndex: view.page, pageSize: view.size },
		},
	});

	const noMatchesMessage =
		hasText(view.q) || view.team !== "all"
			? "Try a different search or team."
			: "This workspace has no members yet.";
	const emptyMessage = rowCount > 0 ? "Choose another page." : noMatchesMessage;

	let body: ReactElement | ReactElement[];
	if (table.getRowModel().rows.length > 0) {
		body = table.getRowModel().rows.map((row) => (
			<TableRow key={row.id}>
				<DataTableCells cells={row.getVisibleCells()} />
			</TableRow>
		));
	} else {
		body = (
			<TableRow>
				<TableCell colSpan={table.getVisibleLeafColumns().length} className="h-32 text-center">
					<EmptyState
						variant="plain"
						icon={<Users />}
						title={rowCount > 0 ? "No members on this page" : "No members found"}
						description={emptyMessage}
						action={
							rowCount > 0 && view.page > 0 ? (
								<Button variant="outline" size="sm" onClick={() => onViewChange({ page: 0 })}>
									Go to first page
								</Button>
							) : undefined
						}
					/>
				</TableCell>
			</TableRow>
		);
	}

	return (
		<div className="w-full space-y-4">
			<div className="flex flex-col items-start justify-between gap-4 sm:flex-row sm:flex-wrap sm:items-center">
				<div className="flex w-full flex-col items-start gap-2 sm:w-auto sm:flex-row sm:flex-wrap sm:items-center sm:gap-3">
					<Label htmlFor="member-search" className="sr-only">
						Search members
					</Label>
					<SearchInput
						className="w-full sm:w-[300px]"
						id="member-search"
						placeholder="Search by name or username…"
						value={view.q}
						onChange={(event) => onViewChange({ q: event.target.value, page: 0 })}
					/>
					<ItemScope items={teamReferences}>
						<Select
							value={view.team}
							onValueChange={requireSelection((team) => onViewChange({ team, page: 0 }))}
							items={teamFilterItems}
						>
							<SelectTrigger
								id="member-team-filter"
								className="w-full sm:w-[200px]"
								aria-label="Filter members by team"
							>
								{!selectedTeam && <Filter />}
								<SelectValue placeholder="Filter by team">
									{selectedTeam && (
										<ItemReference to={selectedTeam} level="named" interactive={false} />
									)}
								</SelectValue>
							</SelectTrigger>
							<SelectContent aria-label="Filter members by team">
								{teamFilterItems.map(({ reference, value, label }) => (
									<SelectItem
										key={value}
										value={value}
										label={label}
										disabled={reference !== undefined && !isVisibleReference(reference)}
									>
										{reference ? (
											<ItemReference to={reference} level="named" interactive={false} />
										) : (
											label
										)}
									</SelectItem>
								))}
							</SelectContent>
						</Select>
					</ItemScope>
				</div>
				<div className="flex items-center gap-2">
					<DropdownMenu>
						<DropdownMenuTrigger render={<Button variant="outline" />}>
							Columns <ChevronDown />
						</DropdownMenuTrigger>
						<DropdownMenuContent align="end">
							<DropdownMenuGroup>
								{table
									.getAllColumns()
									.filter((column) => column.getCanHide())
									.map((column) => (
										<DropdownMenuCheckboxItem
											key={column.id}
											value={column.id}
											className="capitalize"
											checked={column.getIsVisible()}
											onCheckedChange={(value) => column.toggleVisibility(value)}
										>
											{column.id}
										</DropdownMenuCheckboxItem>
									))}
							</DropdownMenuGroup>
						</DropdownMenuContent>
					</DropdownMenu>
				</div>
			</div>

			<ItemScope items={members.flatMap((member) => member.identities)}>
				<Table bordered aria-label="Workspace members" aria-busy={loading || updating || undefined}>
					<DataTableHeader table={table} />
					{loading ? (
						// A page of placeholder rows under the real header, one cell per visible column.
						<TableSkeleton
							columns={table
								.getVisibleLeafColumns()
								.map((column) => SKELETON_WIDTHS[column.id] ?? null)}
							rows={view.size}
						/>
					) : (
						<PendingMembers value={pendingAccountIds}>
							<TableBody>{body}</TableBody>
						</PendingMembers>
					)}
				</Table>
			</ItemScope>

			<div className="flex flex-col items-center justify-between gap-4 sm:flex-row">
				<div role="status" className="order-2 flex-1 text-sm text-muted-foreground sm:order-1">
					{/* No count until the members are in: "0 of 0" while loading would read as a result. */}
					{!loading && (
						<span>
							{updating ? (
								showUpdating && "Updating members…"
							) : (
								<>
									Showing {table.getRowModel().rows.length} of {table.getRowCount()}{" "}
									{table.getRowCount() === 1 ? "member" : "members"}
								</>
							)}
						</span>
					)}
				</div>
				<div className="order-1 flex flex-col items-center gap-4 sm:order-2 sm:flex-row sm:gap-6">
					<div className="flex items-center gap-2">
						<Label
							id="member-rows-per-page-label"
							htmlFor="member-rows-per-page"
							className="whitespace-nowrap"
						>
							Rows per page
						</Label>
						<Select
							value={`${table.state.pagination.pageSize}`}
							onValueChange={requireSelection((value) => table.setPageSize(Number(value)))}
							items={pageSizeItems}
						>
							<SelectTrigger id="member-rows-per-page" className="w-[70px]">
								<SelectValue />
							</SelectTrigger>
							<SelectContent side="top" aria-labelledby="member-rows-per-page-label" />
						</Select>
					</div>

					<Pagination
						page={table.state.pagination.pageIndex + 1}
						pageCount={table.getPageCount()}
						{...(pageLinks ?? { onPageChange: (page: number) => table.setPageIndex(page - 1) })}
					/>
				</div>
			</div>
		</div>
	);
}

import { Link } from "@tanstack/react-router";
import {
	type ColumnVisibilityState,
	createColumnHelper,
	FlexRender,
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
import { Fragment, type ReactElement, useMemo, useRef, useState } from "react";
import { useSpinDelay } from "@/lib/use-spin-delay";

import type { TeamInfo } from "@/api/types.gen";
import {
	MEMBER_PUBLIC_ACTIVITY_DEFS,
	memberPublicActivity,
} from "@/areas/workspaces/vocabulary/member-public-activity-defs";
import {
	ACCOUNT_STATUS_LABELS,
	accountStatusLabel,
} from "@/components/patterns/access/account-status";
import { PeopleLink } from "@/components/patterns/details/PeopleLink";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import {
	type DataTableFeatures,
	dataTableFeatures,
} from "@/components/patterns/results/data-table";
import { DataTableHeader, DataTableCells } from "@/components/patterns/results/DataTableHeader";
import { EditList } from "@/components/patterns/results/EditList";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { StatusTooltip } from "@/components/practice-vocabulary/StatusTooltip";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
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
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { TableSkeleton, Table, TableBody, TableCell, TableRow } from "@/components/ui/table";
import { Toggle } from "@/components/ui/toggle";
import { useMediaQuery } from "@/hooks/use-media-query";
import { formatDate } from "@/lib/dates";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import { hasText } from "@/lib/text";
import {
	hasMinimumWorkspaceRole,
	WORKSPACE_ROLE_LABELS,
	type WorkspaceRole,
} from "@/lib/workspace-roles";

import { PendingMembers, useMemberPending } from "./pending-members";
import {
	memberFilterLabel,
	memberFilters,
	type MemberFilter,
	type WorkspaceMemberRow,
} from "./workspace-members";

const columnHelper = createColumnHelper<DataTableFeatures, WorkspaceMemberRow>();

const ALL_ROLES: readonly WorkspaceRole[] = ["OWNER", "ADMIN", "MEMBER"];

/** The width each column's placeholder promises, by column id; a column the reader hid has none. */
const SKELETON_WIDTHS: Record<string, string> = {
	name: "w-32",
	username: "w-24",
	account: "w-16",
	"AI choice": "w-20",
	role: "w-20",
	joined: "w-20",
	"review scope": "w-16",
	"public activity": "w-24",
	visibility: "w-6",
	actions: "w-6",
};

export type BulkMemberChange =
	| { kind: "visibility"; hidden: boolean }
	| { kind: "role"; role: WorkspaceRole }
	| { kind: "remove" };

interface WorkspaceMembersTableProps {
	workspaceSlug?: string;
	onBulkChange?: (members: readonly WorkspaceMemberRow[], change: BulkMemberChange) => void;
	savingBulk?: boolean;
	single?: boolean;
	showChoices?: boolean;
	showHidden?: boolean;
	showFormer?: boolean;
	onShowFormer?: (show: boolean) => void;
	grouped?: boolean;
	onGroup?: (grouped: boolean) => void;
	onShowHidden?: (show: boolean) => void;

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
	/** The member whose role change is in flight; only that member's role control waits. */
	pendingRoleAccountId?: string;
	/**
	 * The provider whose organization or group roster sets roles here, such as GitHub. Absent where
	 * no provider sets roles, so the table names no source.
	 */
	providerLabel?: string;
	/**
	 * Present for an admin. Lets the provider set a role that someone set in Hephaestus; the role
	 * changes at the next sync.
	 */
	onFollowProvider?: (member: WorkspaceMemberRow) => void;
	/** The member whose role is about to follow the provider; only that member's action waits. */
	pendingFollowAccountId?: string;
	/**
	 * Present for a reader who may remove members. The server lets the reader remove exactly the
	 * members whose role they may manage (`assignableRoles`). `trigger` is the row's Actions menu,
	 * where focus returns after the confirmation.
	 */
	onRemove?: (member: WorkspaceMemberRow, trigger: HTMLElement) => void;
	/** The members whose removal is in flight; only their rows wait. */
	removingAccountIds?: ReadonlySet<string>;
	/** Adds back a member who left, with the role they had. Offered on the rows the reader manages. */
	onAddBack?: (member: WorkspaceMemberRow, trigger: HTMLElement) => void;
	/** The reader's own account. Their own row offers no removal: leaving locks them out of this page. */
	readerAccountId?: string;
	view: WorkspaceMembersTableView;
	onViewChange: (patch: Partial<WorkspaceMembersTableView>) => void;
	pageLinks?: PaginationLinks;
}

export interface WorkspaceMembersTableView {
	choice?: MemberFilter;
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
	providerLabel: string;
	onFollowProvider?: (member: WorkspaceMemberRow) => void;
	pending: boolean;
}

/** Who set a member's role, and for a role set in Hephaestus, the way back to the provider's. */
function RoleSourceNote({ member, providerLabel, onFollowProvider, pending }: RoleSourceNoteProps) {
	const { role, roleSource } = member.membership;
	if (roleSource === "PROVIDER") {
		return <p className="text-xs text-muted-foreground">From {providerLabel}</p>;
	}
	return (
		<div className="flex flex-wrap items-center gap-x-2 text-xs text-muted-foreground">
			<span>Set in Hephaestus</span>
			{onFollowProvider && !hasMinimumWorkspaceRole(role, "OWNER") && (
				<Button
					pending={pending}
					variant="link"
					size="inline"
					aria-label={`Use ${providerLabel} role for ${member.name}`}
					// A role is a grant: ADR 0170 decision 4 keeps it from page tools.
					data-agent-hidden
					onClick={() => onFollowProvider(member)}
				>
					Use {providerLabel} role
				</Button>
			)}
		</div>
	);
}

/**
 * Whether a member still has to answer the public activity question. A member who answered draws no
 * badge, and the answer itself is never shown.
 */
function PublicActivityStatus({ row }: { row: WorkspaceMemberRow }) {
	if (row.membership.publicActivityAnswered === null) {
		return null;
	}
	const status = memberPublicActivity(row.membership);
	if (status === null) {
		return <span className="sr-only">Answered</span>;
	}
	const def = MEMBER_PUBLIC_ACTIVITY_DEFS[status];
	return (
		<StatusTooltip
			openOnTap
			def={def}
			render={
				<StatusBadge
					def={def}
					render={<button type="button" />}
					aria-label={`${def.label}: ${row.name}`}
					className="cursor-help"
				/>
			}
		/>
	);
}

interface MemberActionsProps {
	member: WorkspaceMemberRow;
	onRemove?: WorkspaceMembersTableProps["onRemove"];
	onAddBack?: WorkspaceMembersTableProps["onAddBack"];
}

/**
 * Remove for a current member, Add back for one who left. While the change is out, the trigger is a
 * pending button: it does not open, and it stays focusable, so the confirmation dialog can return
 * focus to it. A natively disabled button would drop focus to the page.
 */
function MemberActions({ member, onRemove, onAddBack }: MemberActionsProps) {
	const trigger = useRef<HTMLButtonElement>(null);
	const pending = useMemberPending(member.membership.account.id);
	const left = member.membership.leftAt !== null;
	const act = left ? onAddBack : onRemove;
	if (act === undefined) {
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
		return <span className="sr-only">{ACCOUNT_STATUS_LABELS.ACTIVE}</span>;
	}
	return (
		<Badge variant={account.status === "UNCLAIMED" ? "outline" : "destructive"}>
			{account.status === "UNCLAIMED" ? "Not signed in yet" : accountStatusLabel(account.status)}
		</Badge>
	);
}

const NO_SELECTION: readonly WorkspaceMemberRow[] = [];

export function WorkspaceMembersTable({
	workspaceSlug,
	onBulkChange,
	savingBulk,
	single,
	showChoices,
	showHidden,
	showFormer,
	onShowFormer,
	grouped,
	onGroup,
	onShowHidden,
	members,
	rowCount,
	teams,
	loading = false,
	updating = false,
	onToggleHidden,
	onRoleChange,
	assignableRoles = ALL_ROLES,
	pendingRoleAccountId,
	providerLabel,
	onFollowProvider,
	pendingFollowAccountId,
	onRemove,
	removingAccountIds,
	onAddBack,
	readerAccountId,
	view,
	onViewChange,
	pageLinks,
}: WorkspaceMembersTableProps) {
	const [editing, setEditing] = useState(false);
	const [chosenIds, setChosenIds] = useState<ReadonlySet<string>>(new Set());
	const [confirmation, setConfirmation] = useState<{
		change: BulkMemberChange;
		members: readonly WorkspaceMemberRow[];
	} | null>(null);
	const visible = useMemo(
		() =>
			!editing || loading || updating
				? NO_SELECTION
				: members.filter(
						({ membership }) =>
							membership.account.id !== readerAccountId &&
							membership.leftAt === null &&
							!hasMinimumWorkspaceRole(membership.role, "OWNER") &&
							assignableRoles.includes(membership.role),
					),
		[assignableRoles, editing, loading, members, readerAccountId, updating],
	);
	const chosen = visible.filter(({ membership }) => chosenIds.has(membership.account.id));
	const activeMembers = chosen.filter(({ membership }) => membership.leftAt === null);
	const changeVisibility = (hidden: boolean) => {
		const affected = chosen.filter(({ membership }) => membership.hidden !== hidden);
		if (affected.length > 0) {
			onBulkChange?.(affected, { kind: "visibility", hidden });
		}
	};
	const endEditing = () => {
		setEditing(false);
		setChosenIds(new Set());
	};

	const showUpdating = useSpinDelay(updating, { delay: 1000, minDuration: 0 });
	// The server answers for a workspace admin, and only where the workspace publishes public activity.
	const showsPublicActivity = members.some(
		({ membership }) => membership.publicActivityAnswered !== null,
	);
	const [columnVisibility, setColumnVisibility] = useState<ColumnVisibilityState>({
		username: view.sort === "username",
		joined: false,
	});
	// Identity matters as much as the value: `useTable` republishes controlled state on every render,
	// so a fresh array here writes the sorting atom every time the parent re-renders.
	const teamsFor = useMemo(() => {
		const byLogin = new Map<string, TeamInfo[]>();
		for (const team of teams) {
			for (const member of team.members) {
				const login = member.login.toLowerCase();
				const matching = byLogin.get(login) ?? [];
				matching.push(team);
				byLogin.set(login, matching);
			}
		}
		return byLogin;
	}, [teams]);

	const sorting = useMemo<SortingState>(
		() => [{ id: view.sort, desc: view.desc }],
		[view.sort, view.desc],
	);

	// TanStack Table caches its column model — and every row model derived from it — against the
	// identity of this array, so a fresh one each render rebuilds all of them.
	const columns = useMemo(() => {
		const roleItems = assignableRoles.map((role) => ({
			value: role,
			label: WORKSPACE_ROLE_LABELS[role],
		}));
		return columnHelper.columns([
			...(editing
				? [
						columnHelper.display({
							id: "choose",
							enableHiding: false,
							header: () => <span className="sr-only">Select people</span>,
							cell: ({ row }) => {
								const { id } = row.original.membership.account;
								if (!visible.some(({ membership }) => membership.account.id === id)) {
									return null;
								}
								return (
									<Checkbox
										aria-label={`Select ${row.original.name}`}
										checked={chosenIds.has(id)}
										disabled={savingBulk}
										onCheckedChange={(checked) => {
											setChosenIds((current) => {
												const next = new Set(current);
												if (checked) {
													next.add(id);
												} else {
													next.delete(id);
												}
												return next;
											});
										}}
									/>
								);
							},
						}),
					]
				: []),
			columnHelper.accessor((row) => row.name, {
				id: "name",
				header: "Name",
				enableHiding: false,
				meta: { className: "member-name sticky left-0 z-10 bg-card" },
				cell: ({ row }) =>
					workspaceSlug === undefined ? (
						<span className="font-medium">{row.original.name}</span>
					) : (
						<div className="flex items-center gap-2">
							<PeopleLink
								subject={{
									kind: "person",
									name: row.original.name,
									avatarUrl: row.original.membership.account.avatarUrl,
								}}
								render={
									<Link
										to="/w/$workspaceSlug/people/$personId"
										params={{ workspaceSlug, personId: row.original.membership.account.id }}
									/>
								}
							/>
							{row.original.membership.account.id === readerAccountId && (
								<span className="text-xs text-muted-foreground">You</span>
							)}
						</div>
					),
			}),
			...(workspaceSlug === undefined
				? []
				: [
						columnHelper.display({
							id: "teams",
							header: () => "Teams",
							cell: ({ row }) => {
								const login = row.original.membership.account.identities.find(
									(identity) => getProviderLabel(identity.provider) === providerLabel,
								)?.login;
								return (
									<div className="flex flex-wrap gap-2">
										{(teamsFor.get(login?.toLowerCase() ?? "") ?? []).map((team) => (
											<PeopleLink
												key={team.id}
												subject={{ kind: "team", name: team.name }}
												render={
													<Link
														to="/w/$workspaceSlug/teams/$teamId"
														params={{ workspaceSlug, teamId: String(team.id) }}
													/>
												}
											/>
										))}
									</div>
								);
							},
						}),
					]),

			columnHelper.accessor((row) => row.logins.join(" "), {
				id: "username",
				header: "Username",
				cell: ({ row }) => (
					<ul className="space-y-0.5">
						{row.original.membership.account.identities
							.filter((identity) => hasText(identity.login))
							.map((identity) => (
								<li key={`${identity.provider}:${identity.login ?? ""}`}>
									{identity.login}{" "}
									<span className="text-muted-foreground">
										({getProviderLabel(identity.provider)})
									</span>
								</li>
							))}
					</ul>
				),
			}),
			columnHelper.display({
				id: "account",
				header: () => "Account",
				cell: ({ row }) => <AccountStatus row={row.original} />,
			}),
			columnHelper.display({
				id: "role",
				header: () => "Role",
				cell: ({ row }) => {
					const { account, role } = row.original.membership;
					const manages = onRoleChange !== undefined && assignableRoles.includes(role);
					return (
						<div className="space-y-1">
							{manages ? (
								<MemberRoleSelect
									member={row.original}
									items={roleItems}
									onRoleChange={onRoleChange}
								/>
							) : (
								WORKSPACE_ROLE_LABELS[role]
							)}
							{providerLabel !== undefined && (
								<RoleSourceNote
									member={row.original}
									providerLabel={providerLabel}
									onFollowProvider={manages ? onFollowProvider : undefined}
									pending={pendingFollowAccountId === account.id}
								/>
							)}
						</div>
					);
				},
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
				header: () => "In review scope",
				cell: ({ row }) => (
					<span className="text-muted-foreground">
						{row.original.membership.inReviewScope ? "Yes" : "No"}
					</span>
				),
			}),
			...(showChoices === true
				? [
						columnHelper.display({
							id: "AI choice",
							header: () => "AI choice",
							cell: ({ row }) => {
								const answer = row.original.membership.aiChoice;
								if (answer == null) {
									return null;
								}
								return (
									<div data-agent-hidden>
										<span>{memberFilterLabel(answer.choice ?? "UNANSWERED")}</span>
										{answer.chosenAt && (
											<time
												dateTime={answer.chosenAt.toISOString()}
												className="block text-xs text-muted-foreground"
											>
												{formatDate(answer.chosenAt)}
											</time>
										)}
									</div>
								);
							},
						}),
					]
				: []),
			...(showsPublicActivity
				? [
						columnHelper.display({
							id: "public activity",
							header: () => "Public activity",
							cell: ({ row }) => <PublicActivityStatus row={row.original} />,
						}),
					]
				: []),
			...(onToggleHidden
				? [
						columnHelper.display({
							id: "visibility",
							// Hiding a row's own controls is not a useful affordance.
							enableHiding: false,
							header: () => "Shown in Work",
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
							meta: { className: "sticky right-0 z-10 w-10 bg-card" },
							header: () => <span className="sr-only">Actions</span>,
							cell: ({ row }) => {
								const { account, role } = row.original.membership;
								if (!assignableRoles.includes(role) || account.id === readerAccountId) {
									return null;
								}
								return (
									<MemberActions member={row.original} onRemove={onRemove} onAddBack={onAddBack} />
								);
							},
						}),
					]
				: []),
		]);
	}, [
		workspaceSlug,
		teamsFor,
		editing,
		visible,
		chosenIds,
		savingBulk,
		onToggleHidden,
		onRoleChange,
		assignableRoles,
		providerLabel,
		onFollowProvider,
		pendingFollowAccountId,
		showChoices,
		showsPublicActivity,
		onRemove,
		onAddBack,
		readerAccountId,
	]);

	const sortedTeams = [...teams].sort((a, b) => a.name.localeCompare(b.name));

	const filterItems = [
		{ value: "all" as const, label: "All members" },
		...memberFilters
			.filter(
				(choice) =>
					showChoices === true || choice === "NOT_SIGNED_IN" || choice === "OUTSIDE_REVIEW_SCOPE",
			)
			.map((value) => ({ value, label: memberFilterLabel(value) })),
	];
	const teamFilterItems = [
		{ value: "all", label: "All teams" },
		{ value: "none", label: "No team" },
		...sortedTeams.map((team) => ({ value: team.id.toString(), label: team.name })),
	];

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
		getRowId: ({ membership }) => membership.account.id,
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
			? "Try a different name or team."
			: "This workspace has no members yet.";
	const emptyMessage = rowCount > 0 ? undefined : noMatchesMessage;

	let body: ReactElement | ReactElement[];
	const compact = useMediaQuery("(width < 40rem)");
	const { rows } = table.getRowModel();
	const renderRow = (row: (typeof rows)[number]) => {
		const cells = row.getVisibleCells();
		if (!compact) {
			return (
				<TableRow key={row.id}>
					<DataTableCells cells={cells} />
				</TableRow>
			);
		}
		const content = (id: string) => {
			const cell = cells.find(({ column }) => column.id === id);
			return cell === undefined ? undefined : <FlexRender cell={cell} />;
		};
		const primary = new Set(["choose", "name", "teams", "role", "visibility", "actions"]);
		const details = cells.filter(({ column }) => !primary.has(column.id));
		return (
			<TableRow key={row.id}>
				<TableCell className="min-w-0 whitespace-normal">
					<div className="flex items-start gap-2">
						{content("choose")}
						<div className="min-w-0 flex-1 space-y-2">
							{content("name")}
							{content("teams")}
							{content("role")}
							{details.length > 0 && (
								<details className="text-xs text-muted-foreground">
									<summary className="w-fit cursor-pointer">Member details</summary>
									<dl className="mt-2 grid grid-cols-[auto_1fr] gap-x-3 gap-y-1">
										{details.map((cell) => (
											<Fragment key={cell.id}>
												<dt className="first-letter:uppercase">
													{cell.column.id === "review scope" ? "In review scope" : cell.column.id}
												</dt>
												<dd className="min-w-0 wrap-anywhere">
													<FlexRender cell={cell} />
												</dd>
											</Fragment>
										))}
									</dl>
								</details>
							)}
						</div>
						{content("visibility")}
						{content("actions")}
					</div>
				</TableCell>
			</TableRow>
		);
	};
	if (grouped === true && workspaceSlug !== undefined && sortedTeams.length > 0) {
		const groups = sortedTeams.filter(
			(team) => view.team === "all" || view.team === String(team.id),
		);
		const groupRows = (teamId: number) =>
			rows.filter(({ original }) => {
				const login = original.membership.account.identities.find(
					(identity) => getProviderLabel(identity.provider) === providerLabel,
				)?.login;
				return (teamsFor.get(login?.toLowerCase() ?? "") ?? []).some((team) => team.id === teamId);
			});
		const unassigned = rows.filter(({ original }) => {
			const login = original.membership.account.identities.find(
				(identity) => getProviderLabel(identity.provider) === providerLabel,
			)?.login;
			return !teamsFor.has(login?.toLowerCase() ?? "");
		});
		body = [
			...groups.map((team) => (
				<Fragment key={team.id}>
					<TableRow variant="static">
						<TableCell colSpan={table.getVisibleLeafColumns().length}>
							<h2>
								<PeopleLink
									subject={{ kind: "team", name: team.name }}
									render={
										<Link
											to="/w/$workspaceSlug/teams/$teamId"
											params={{ workspaceSlug, teamId: String(team.id) }}
										/>
									}
								/>
							</h2>
						</TableCell>
					</TableRow>
					{groupRows(team.id).map(renderRow)}
				</Fragment>
			)),
			...unassigned.map(renderRow),
		];
	} else if (rows.length > 0) {
		body = rows.map(renderRow);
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
		<div className="@container/member-list w-full space-y-4">
			{single !== true && (
				<div className="flex flex-wrap items-center gap-x-3 gap-y-2">
					<Label htmlFor="member-search" className="sr-only">
						Search members
					</Label>
					<SearchInput
						className="w-full sm:w-48"
						id="member-search"
						placeholder="Search by name or username…"
						value={view.q}
						onChange={(event) => onViewChange({ q: event.target.value, page: 0 })}
					/>
					<Select
						value={view.team}
						onValueChange={requireSelection((team) => onViewChange({ team, page: 0 }))}
						items={teamFilterItems}
					>
						<SelectTrigger
							id="member-team-filter"
							className="w-full min-[420px]:w-36"
							aria-label="Filter members by team"
						>
							<Filter />
							<SelectValue placeholder="Filter by team" />
						</SelectTrigger>
						<SelectContent aria-label="Filter members by team" />
					</Select>
					<Select
						value={view.choice ?? "all"}
						items={filterItems}
						onValueChange={requireSelection((choice) =>
							onViewChange({ choice: choice === "all" ? undefined : choice, page: 0 }),
						)}
					>
						<SelectTrigger aria-label="Filter members" className="w-full min-[420px]:w-auto">
							<SelectValue />
						</SelectTrigger>
						<SelectContent aria-label="Member filters" />
					</Select>
					<div className="flex flex-wrap items-center gap-1">
						{onGroup && teams.length > 0 && (
							<Toggle variant="outline" pressed={grouped === true} onPressedChange={onGroup}>
								Group by team
							</Toggle>
						)}
						{onShowFormer && (
							<Toggle
								variant="outline"
								pressed={showFormer === true}
								onPressedChange={onShowFormer}
							>
								Left
							</Toggle>
						)}
						{onShowHidden && (
							<Toggle
								variant="outline"
								pressed={showHidden === true}
								onPressedChange={onShowHidden}
							>
								Hidden
							</Toggle>
						)}
					</div>
					<div className="ml-auto flex items-center gap-2">
						{onBulkChange && (
							<Button
								variant="outline"
								disabled={savingBulk}
								onClick={editing ? endEditing : () => setEditing(true)}
							>
								{editing ? "Done" : "Edit list"}
							</Button>
						)}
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
			)}
			{editing && (
				<EditList
					visibleCount={visible.length}
					chosenCount={chosen.length}
					onChooseVisible={(choose) =>
						setChosenIds(
							new Set(choose ? visible.map(({ membership }) => membership.account.id) : []),
						)
					}
				>
					<DropdownMenu>
						<DropdownMenuTrigger
							render={
								<Button
									variant="outline"
									size="sm"
									disabled={chosen.length === 0 || savingBulk}
									data-agent-hidden
								/>
							}
						>
							Change role
						</DropdownMenuTrigger>
						<DropdownMenuContent>
							{assignableRoles
								.filter((role) => !hasMinimumWorkspaceRole(role, "OWNER"))
								.map((role) => (
									<DropdownMenuItem
										key={role}
										onSelect={() =>
											setConfirmation({ change: { kind: "role", role }, members: chosen })
										}
									>
										{WORKSPACE_ROLE_LABELS[role]}
									</DropdownMenuItem>
								))}
						</DropdownMenuContent>
					</DropdownMenu>
					<Button
						variant="outline"
						size="sm"
						disabled={savingBulk === true || !chosen.some(({ membership }) => !membership.hidden)}
						onClick={() => changeVisibility(true)}
					>
						Hide
					</Button>
					<Button
						variant="outline"
						size="sm"
						disabled={savingBulk === true || !chosen.some(({ membership }) => membership.hidden)}
						onClick={() => changeVisibility(false)}
					>
						Show
					</Button>
					<Button
						variant="outline"
						size="sm"
						disabled={savingBulk === true || activeMembers.length === 0}
						onClick={() => setConfirmation({ change: { kind: "remove" }, members: activeMembers })}
					>
						Remove
					</Button>
				</EditList>
			)}
			<ConfirmDialog
				subject={confirmation}
				title={({ change }) =>
					change.kind === "remove" ? "Remove selected people?" : "Change roles?"
				}
				description={({ change }) =>
					change.kind === "role"
						? `Give these people the ${WORKSPACE_ROLE_LABELS[change.role]} role.`
						: "These people will lose access to the workspace."
				}
				details={({ members: affected }) => (
					<ul className="max-h-48 overflow-y-auto text-sm">
						{affected.map((member) => (
							<li key={member.membership.account.id}>{member.name}</li>
						))}
					</ul>
				)}
				confirmLabel={({ change }) => (change.kind === "remove" ? "Remove people" : "Change roles")}
				confirmVariant={({ change }) => (change.kind === "remove" ? "destructive" : "default")}
				agentHidden
				onConfirm={({ members: affected, change }) => onBulkChange?.(affected, change)}
				onClose={() => setConfirmation(null)}
			/>

			<Table
				bordered
				aria-label="Workspace members"
				aria-busy={loading || updating || undefined}
				className="max-sm:[&_th:not(.member-name)]:hidden"
			>
				<DataTableHeader table={table} />
				{loading ? (
					// A page of placeholder rows under the real header, one cell per visible column.
					<TableSkeleton
						columns={
							compact
								? ["w-36"]
								: table.getVisibleLeafColumns().map((column) => SKELETON_WIDTHS[column.id] ?? null)
						}
						rows={view.size}
					/>
				) : (
					<PendingMembers value={{ role: pendingRoleAccountId, removing: removingAccountIds }}>
						<TableBody>{body}</TableBody>
					</PendingMembers>
				)}
			</Table>

			{single !== true && (
				<div className="flex flex-col items-center justify-between gap-4 @3xl/member-list:flex-row">
					<div
						role="status"
						className="order-2 text-sm text-muted-foreground @3xl/member-list:order-1"
					>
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
					<div className="order-1 grid w-full min-w-0 items-center justify-items-center gap-4 @3xl/member-list:order-2 @3xl/member-list:w-auto @3xl/member-list:flex-1 @3xl/member-list:grid-cols-[auto_minmax(17rem,1fr)] @3xl/member-list:gap-6">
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
			)}
		</div>
	);
}

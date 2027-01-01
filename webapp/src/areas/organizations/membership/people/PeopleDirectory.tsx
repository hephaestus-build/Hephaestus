import { lazyRouteComponent, useSearch } from "@tanstack/react-router";
import { cn } from "cn";
import { ChevronLeftIcon, XIcon } from "lucide-react";
import { Suspense, type ReactNode } from "react";
import type { PersonAutomatedBy } from "@/api/types.gen";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { LevelLoading } from "@/components/patterns/status/LevelStates";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PersonAvatar } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import { DrawerBody, DrawerClose, DrawerHeader, DrawerTitle } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
	TableSkeleton,
} from "@/components/ui/table";
import type { LibraryAdapter } from "@/domain/integrations/contract/define-integration";
import { structureView } from "@/domain/integrations/structure-tree";
import { personLevel, structureLevel } from "@/domain/items/levels/level-kinds";
import { useWorkTrail } from "@/domain/items/levels/work-trail";
import { WorkLevelLink } from "@/domain/items/levels/WorkLevelLink";
import { WorkLevelStack } from "@/domain/items/levels/WorkLevelStack";
import { PersonRow } from "@/domain/people/PersonRow";
import { allStructures, type Structure } from "@/domain/people/structure";
import { StructurePicture } from "@/domain/people/StructurePicture";
import { StructureRow } from "@/domain/people/StructureRow";
import { WORKSPACE_ROLE_LABELS, type WorkspaceRole } from "@/domain/workspaces/workspace-roles";
import type { LoadState } from "@/lib/panel-state";
import { andList } from "@/lib/text";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";
import { ActivityVisibility } from "./ActivityVisibility";
import { MembersNotVisible, membershipDetails } from "./membership-details";
import { peopleKinds, peopleStack, type PeopleException } from "./people-address";
import { EXCEPTION_TEXT } from "./people-exceptions";
import { StructureFilter } from "./StructureFilter";

const PersonDrawer = lazyRouteComponent(async () => import("./PersonDrawer"), "PersonDrawer");
const PersonPage = lazyRouteComponent(async () => import("./PersonPage"), "PersonPage");
const StructureDrawer = lazyRouteComponent(
	async () => import("./StructureDrawer"),
	"StructureDrawer",
);

function LoadingDrawer({ nested, title }: { nested: boolean; title: string }) {
	return (
		<>
			<DrawerHeader className="flex-row items-center gap-2">
				<DrawerClose render={<Button variant="ghost" size="icon-sm" />}>
					{nested ? <ChevronLeftIcon className="rtl:rotate-180" /> : <XIcon />}
					<span className="sr-only">{nested ? "Back" : "Close"}</span>
				</DrawerClose>
				<DrawerTitle>{title}</DrawerTitle>
			</DrawerHeader>
			<DrawerBody>
				<LevelLoading label="Loading details…" />
			</DrawerBody>
		</>
	);
}

export interface DirectoryEntry {
	id: string;
	name: string;
	avatarUrl?: string;
	accountId?: string;
	workspaceRole?: WorkspaceRole;
	isYou?: boolean;
	/** Only workspace and instance admins get it. */
	hidden?: boolean;
	/** The connected tools in which this member has not connected an account. Only they and workspace admins get it. */
	toConnect?: { tool: LibraryAdapter; host?: string }[];
	accounts: {
		key: string;
		tool: LibraryAdapter;
		login: string;
		host?: string;
		href?: string;
		structures: string[];
		automated: boolean;
		automatedBy?: PersonAutomatedBy;
	}[];
}
export interface DirectoryData {
	structures: Structure[];
	people: DirectoryEntry[];
}
export interface DirectoryView {
	structure?: string;
	person?: string;
	q?: string;
	/** Only the people for whom this is not set up. It leaves when a team or group is chosen. */
	show?: PeopleException;
}
interface Props {
	/** What a workspace admin can set on a person. */
	adminControls?: (person: DirectoryEntry) => ReactNode;
	/** What a workspace admin can set on a team or group. */
	setup?: (structure: Structure) => ReactNode;
	retryRef?: React.Ref<HTMLButtonElement>;
	personStates?: ReadonlyMap<string, LoadState>;
	structureRoster: (key: string) => ReactNode;
	visiblePeople?: DirectoryEntry[];
	state?: LoadState;
	data: DirectoryData;
	more?: MorePages;
	view: DirectoryView;
	/** The groups that a workspace admin can narrow the list to. */
	exceptions?: readonly PeopleException[];
	onChange: (view: DirectoryView) => void;
	workspaceSlug: string;
}

function ChildStructures({
	structures,
	entry,
}: {
	structures: Structure[];
	entry: DirectoryEntry;
}) {
	const shown = structures.slice(0, 4);
	return (
		<div className="grid min-w-0 grid-cols-[minmax(0,1fr)_auto] items-center gap-2 @min-[18rem]/structures:grid-cols-[repeat(2,minmax(0,1fr))_1.75rem] @min-[29rem]/structures:grid-cols-[repeat(3,minmax(0,1fr))_1.75rem] @min-[39rem]/structures:grid-cols-[repeat(4,minmax(0,1fr))_1.75rem]">
			{shown.map((structure, index) => {
				const membership = structure.members.find((member) => member.person === entry.id);
				const child = structure.children.find((candidate) =>
					entry.accounts.some((account) => account.structures.includes(candidate.key)),
				);
				const secondary = membership?.roleName ?? child?.name;
				return (
					<div
						key={structure.key}
						className={cn(
							"min-w-0 only:col-span-full",
							[
								undefined,
								"hidden @min-[18rem]/structures:block",
								"hidden @min-[29rem]/structures:block",
								"hidden @min-[39rem]/structures:block",
							][index],
						)}
					>
						<StructureRow
							structure={structure}
							link={
								<WorkLevelLink
									level={structureLevel(structure.key)}
									aria-label={`${structure.tool.name} ${structure.name}`}
								/>
							}
							detail={secondary}
						/>
					</div>
				);
			})}
			{structures.length > 1 && (
				<InlineLink
					tone="muted"
					size="xs"
					render={<WorkLevelLink level={personLevel(entry.id)} />}
					className={cn(
						"shrink-0",
						structures.length === 2 && "@min-[18rem]/structures:hidden",
						structures.length === 3 && "@min-[29rem]/structures:hidden",
						structures.length === 4 && "@min-[39rem]/structures:hidden",
					)}
				>
					<span className="@min-[18rem]/structures:hidden">+{structures.length - 1}</span>
					{structures.length > 2 && (
						<span className="hidden @min-[18rem]/structures:inline @min-[29rem]/structures:hidden">
							+{structures.length - 2}
						</span>
					)}
					{structures.length > 3 && (
						<span className="hidden @min-[29rem]/structures:inline @min-[39rem]/structures:hidden">
							+{structures.length - 3}
						</span>
					)}
					{structures.length > 4 && (
						<span className="hidden @min-[39rem]/structures:inline">+{structures.length - 4}</span>
					)}
					<span className="sr-only"> more memberships for {entry.name}</span>
				</InlineLink>
			)}
		</div>
	);
}

type PeopleEntry = ReturnType<typeof peopleStack>[number];

const EVERYONE = "everyone";

/** For a workspace admin: everybody, or only the people for whom one thing is not set up. */
function ShowSelect({
	exceptions,
	value,
	onChange,
}: {
	exceptions: readonly PeopleException[];
	value: PeopleException | undefined;
	onChange: (show: PeopleException | undefined) => void;
}) {
	const items = [
		{ value: EVERYONE, label: "Everyone" },
		...exceptions.map((exception) => ({
			value: exception,
			label: EXCEPTION_TEXT[exception].label,
		})),
	];
	return (
		<Select
			items={items}
			value={value ?? EVERYONE}
			onValueChange={requireSelection((next) =>
				onChange(exceptions.find((exception) => exception === next)),
			)}
		>
			<SelectTrigger aria-label="Show">
				<SelectValue />
			</SelectTrigger>
			<SelectContent aria-label="Show">
				{items.map((item) => (
					<SelectItem key={item.value} value={item.value} label={item.label}>
						{item.label}
					</SelectItem>
				))}
			</SelectContent>
		</Select>
	);
}

/** Search for a person by name or account. Filter by membership and open a row to see the person's roles. */
export function PeopleDirectory({
	adminControls,
	setup,
	retryRef,
	personStates,
	structureRoster,
	visiblePeople,
	state,
	data,
	more,
	view,
	exceptions,
	onChange,
	workspaceSlug,
}: Props) {
	const structures = allStructures(data.structures);
	const selected = structures.find((structure) => structure.key === view.structure);
	const subject = data.people.find((entry) => entry.id === view.person);
	const definition = selected && structureView(selected);
	const choose = (structure?: string) =>
		onChange({ ...view, structure, person: undefined, show: undefined });
	const back = () => onChange({ ...view, person: undefined });
	const rows = visiblePeople ?? data.people;
	const invalid = view.structure !== undefined && !selected;
	const path = selected && structures.find((structure) => structure.children.includes(selected));
	const search = useSearch({ strict: false });
	const stack = peopleStack(search);
	const controls = useDetailStack();
	const current = stack[0]?.kind === "person" ? stack[0].id : undefined;
	const peopleById = new Map(data.people.map((person) => [person.id, person]));
	const structureByKey = new Map(structures.map((structure) => [structure.key, structure]));
	const labelOf = (entry: PeopleEntry) =>
		entry.kind === "person"
			? (peopleById.get(entry.id)?.name ?? "Person")
			: (structureByKey.get(entry.id)?.name ?? "Unavailable");
	const { trail, backTo } = useWorkTrail(peopleKinds);
	const accessOf = (person: DirectoryEntry): ReactNode =>
		adminControls
			? adminControls(person)
			: person.hidden === true && <ActivityVisibility name={person.name} hidden />;
	const levels = (
		<WorkLevelStack
			stack={stack}
			onClose={controls.close}
			pageLabel={subject?.name ?? "People"}
			labelOf={labelOf}
			trail={trail.map((entry) => {
				const person = entry.kind === "person" ? peopleById.get(entry.id) : undefined;
				const structure = entry.kind === "structure" ? structureByKey.get(entry.id) : undefined;
				return {
					label: labelOf(entry),
					personal: entry.kind === "person",
					mark: person ? (
						<PersonAvatar person={person} size="sm" />
					) : (
						structure && <StructurePicture structure={structure} />
					),
				};
			})}
			onBackTo={backTo}
			levels={{
				structure: (entry, at) => {
					const structure = structureByKey.get(entry.id);
					return (
						<Suspense fallback={<LoadingDrawer nested={at.nested} title="Membership" />}>
							<StructureDrawer
								setup={structure && structureView(structure)?.hides === true && setup?.(structure)}
								{...at}
								structure={structure}
								onSelect={choose}
								structures={structures}
								roster={
									structure?.membersVisible === true ? structureRoster(structure.key) : undefined
								}
							/>
						</Suspense>
					);
				},
				person: (entry, at) => {
					const person = peopleById.get(entry.id);
					const parent = at.context.structure;
					const context = parent === undefined ? undefined : structureByKey.get(parent);
					const index = at.nested || subject ? -1 : rows.findIndex((row) => row.id === entry.id);
					return (
						<Suspense fallback={<LoadingDrawer nested={at.nested} title="Person" />}>
							<PersonDrawer
								access={person && accessOf(person)}
								{...at}
								person={person}
								state={personStates?.get(entry.id)}
								structures={data.structures}
								selected={context ?? selected}
								previous={rows[index - 1]}
								next={index >= 0 ? rows[index + 1] : undefined}
								workspaceSlug={workspaceSlug}
								query={view.q}
								show={view.show}
							/>
						</Suspense>
					);
				},
			}}
		/>
	);
	if (view.person !== undefined) {
		return (
			<>
				<Suspense fallback={<LevelLoading label="Loading person…" />}>
					<PersonPage
						access={subject && accessOf(subject)}
						person={subject}
						structures={data.structures}
						selected={selected}
						state={personStates?.get(view.person)}
						onBack={back}
					/>
				</Suspense>
				{subject && levels}
			</>
		);
	}
	return (
		<>
			<div className="@container/where space-y-4">
				<div
					className={cn(
						"grid items-start gap-5",
						data.structures.length > 0 &&
							"@3xl/where:grid-cols-[13rem_minmax(0,1fr)] @5xl/where:gap-9",
					)}
				>
					{data.structures.length > 0 && (
						<StructureFilter
							structures={data.structures}
							value={view.structure}
							onChange={choose}
						/>
					)}
					{invalid ? (
						<EmptyState
							variant="plain"
							title="Nothing to show at this address"
							description="This workspace has no team, group or organization with this address, or you cannot see it."
							action={
								<Button variant="outline" size="sm" onClick={() => choose()}>
									Show all people
								</Button>
							}
						/>
					) : (
						<div className="@container/people min-w-0 space-y-4">
							{selected && (
								<div className="space-y-3">
									{path && (
										<InlineLink render={<WorkLevelLink level={structureLevel(path.key)} />}>
											{path.name}
										</InlineLink>
									)}
									<div className="flex flex-wrap items-center gap-3">
										<StructurePicture structure={selected} size="lg" />
										<div className="min-w-0 grow basis-32">
											<h2 className="text-lg font-semibold wrap-anywhere">
												<InlineLink
													tone="inherit"
													render={<WorkLevelLink level={structureLevel(selected.key)} />}
												>
													{selected.name}
												</InlineLink>
											</h2>
											<div className="flex flex-wrap items-center gap-1 text-xs text-muted-foreground">
												<selected.tool.mark aria-hidden size={14} />
												{selected.tool.name} {definition?.name.toLowerCase()}
												{selected.host !== undefined && <> on {selected.host}</>}
											</div>
										</div>
										<div className="flex flex-wrap items-center gap-3">
											{selected.href !== undefined && (
												<InlineLink href={selected.href} external>
													Open in {selected.tool.name}
												</InlineLink>
											)}
										</div>
									</div>
									{selected.children.length > 0 && (
										<div className="flex flex-wrap items-center gap-x-4 gap-y-2 text-sm @3xl/where:hidden">
											<span className="text-muted-foreground">{definition?.children}</span>
											{selected.children.map((child) => (
												<InlineLink
													key={child.key}
													render={<WorkLevelLink level={structureLevel(child.key)} />}
												>
													{child.name}
												</InlineLink>
											))}
										</div>
									)}
								</div>
							)}

							{selected?.membersVisible === false ? (
								<MembersNotVisible structure={selected} />
							) : (
								<>
									{view.show !== undefined && (
										<div className="space-y-1">
											<h2 className="text-lg font-semibold">{EXCEPTION_TEXT[view.show].label}</h2>
											<p className="text-sm text-muted-foreground">
												{EXCEPTION_TEXT[view.show].next}
											</p>
										</div>
									)}
									<FilterToolbar
										hasFilter={
											view.q !== undefined ||
											view.structure !== undefined ||
											view.show !== undefined
										}
										onReset={() => onChange({})}
									>
										<SearchInput
											aria-label="Search people"
											placeholder="Search names and accounts"
											className="max-w-sm"
											value={view.q ?? ""}
											maxLength={200}
											onValueChange={(q) =>
												onChange({ ...view, person: undefined, q: q || undefined })
											}
										/>
										{/* A team or group has its own read, which cannot narrow so. */}
										{exceptions !== undefined &&
											exceptions.length > 0 &&
											selected === undefined && (
												<ShowSelect
													exceptions={exceptions}
													value={view.show}
													onChange={(show) => onChange({ q: view.q, show })}
												/>
											)}
									</FilterToolbar>
									<PeopleTable
										retryRef={retryRef}
										state={state}
										query={view.q}
										exception={view.show}
										rows={rows}
										showWorkspaceRole={adminControls !== undefined}
										selected={selected}
										current={current}
										more={more}
									/>
								</>
							)}
						</div>
					)}
				</div>
			</div>
			{levels}
		</>
	);
}

function AccountLine({
	accounts,
	name,
	query,
}: {
	accounts: DirectoryEntry["accounts"];
	name?: string;
	query?: string;
}) {
	const term = query?.trim().toLowerCase() ?? "";
	const primary = accounts.find(({ login }) => login.toLowerCase().includes(term)) ?? accounts[0];
	if (!primary) {
		return null;
	}
	const others = accounts.filter((account) => account !== primary);
	const { tool, login, host } = primary;
	return (
		<span className="@container/accounts flex items-center gap-1 text-xs font-normal text-muted-foreground">
			<tool.mark aria-hidden size={14} className="shrink-0" />
			<span className="sr-only">{tool.name}</span>
			<span className={login === name ? "sr-only" : "truncate"}>
				{login !== name && login}
				{host !== undefined &&
					(others.length > 0 ? <span className="sr-only"> on {host}</span> : <> on {host}</>)}
			</span>
			{others.slice(0, 3).map((account) => (
				<span key={account.key} className="shrink-0 @max-[10rem]/accounts:sr-only">
					<account.tool.mark aria-hidden size={14} />
					<span className="sr-only">
						{account.tool.name} {account.login}
						{account.host !== undefined && <> on {account.host}</>}
					</span>
				</span>
			))}
			{others.length > 0 && (
				<span aria-hidden className="shrink-0 @min-[10rem]/accounts:hidden">
					+{others.length}
				</span>
			)}
			{others.length > 3 && (
				<span className="@max-[10rem]/accounts:sr-only">+{others.length - 3}</span>
			)}
		</span>
	);
}

function peopleColumns(
	selected: Structure | undefined,
	rows: DirectoryEntry[],
	showWorkspaceRole: boolean,
) {
	const view = selected && structureView(selected);
	const columns =
		selected && view
			? view.columns.filter((column) =>
					selected.members.some((member) => column.text(member, selected) !== undefined),
				)
			: [];
	const all = selected === undefined;
	const roles = all && showWorkspaceRole && rows.some((row) => row.workspaceRole !== undefined);
	const hasChildren =
		selected !== undefined &&
		allStructures(selected.children).some((child) => child.membersVisible);
	const membership = columns.length > 0;
	const widths = all
		? [
				{ width: null, className: "@md/people:w-[44%]" },
				{ width: null, className: "hidden @md/people:table-column" },
				...(roles ? [{ width: "9rem" }] : []),
			]
		: [
				{
					width: null,
					className: cn(
						(hasChildren || membership) && "w-[48%]",
						hasChildren && "@2xl/people:w-[32%]",
						!hasChildren && "@2xl/people:w-auto",
					),
				},
				...columns.map((column) => ({
					width: column.title === "Role" ? "7.5rem" : null,
					className: "hidden @2xl/people:table-column",
				})),
			];
	if (hasChildren || membership) {
		widths.push({
			width: null,
			className: cn(
				!hasChildren && "@2xl/people:hidden",
				columns.length > 1 && hasChildren && "@2xl/people:w-[25%]",
			),
		});
	}
	return { view, columns, all, roles, hasChildren, membership, widths };
}

/**
 * An empty list says which reason it has: the search, the team or group, the thing that is set up
 * for everybody, or the workspace.
 */
function NoPeople({
	query,
	selected,
	exception,
}: {
	query: string;
	selected?: Structure;
	exception?: PeopleException;
}) {
	if (query !== "") {
		return (
			<EmptyState
				variant="plain"
				title="No matching people"
				description={
					<>
						No name or account {selected && <>in {selected.name} </>}matches “{query}”. Search for a
						part of a name or of an account name.
					</>
				}
			/>
		);
	}
	if (selected) {
		return (
			<EmptyState
				variant="plain"
				title="No people here"
				description={`There is nobody to show in ${selected.name}.`}
			/>
		);
	}
	if (exception) {
		return (
			<EmptyState
				variant="plain"
				title="Nothing to set up"
				description={EXCEPTION_TEXT[exception].none}
			/>
		);
	}
	return (
		<EmptyState
			variant="plain"
			title="No people yet"
			description="People appear here when they join this workspace, or when a connection finds their accounts."
		/>
	);
}

export function PeopleTable({
	retryRef,
	state,
	query,
	exception,
	rows,
	showWorkspaceRole = false,
	selected,
	current,
	more,
}: {
	retryRef?: Props["retryRef"];
	state?: LoadState;
	query?: string;
	exception?: PeopleException;
	rows: DirectoryEntry[];
	showWorkspaceRole?: boolean;
	selected?: Structure;
	current?: string;
	more?: MorePages;
}) {
	if (state?.status === "error") {
		return (
			<QueryErrorAlert
				title="Couldn’t load people"
				retryRef={retryRef}
				error={state.error}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state?.status === "loading") {
		return (
			<Table aria-label="People" aria-busy>
				<TableSkeleton columns={["w-36", "w-28"]} lines={2} rows={8} />
			</Table>
		);
	}
	const refresh = more?.refreshFailure && (
		<QueryErrorAlert title="Couldn’t refresh people" {...more.refreshFailure} />
	);
	if (rows.length === 0) {
		return (
			<>
				{refresh}
				<NoPeople query={query?.trim() ?? ""} selected={selected} exception={exception} />
			</>
		);
	}
	const { view, columns, all, roles, hasChildren, membership, widths } = peopleColumns(
		selected,
		rows,
		showWorkspaceRole,
	);
	return (
		<>
			{refresh}
			<Table
				aria-label="People"
				aria-busy={more?.isLoadingMore}
				columns={widths}
				rowHeight="two-lines"
			>
				<TableHeader>
					<TableRow>
						<TableHead scope="col" className="ps-0">
							Name
						</TableHead>
						{all && (
							<TableHead scope="col" className="hidden px-1 @md/people:table-cell">
								Accounts
							</TableHead>
						)}
						{roles && (
							<TableHead scope="col" className="px-1">
								Workspace role
							</TableHead>
						)}
						{columns.map((column) => (
							<TableHead
								key={column.title}
								scope="col"
								className="hidden px-1 @2xl/people:table-cell"
							>
								{column.title}
							</TableHead>
						))}
						{(hasChildren || membership) && (
							<TableHead scope="col" className={cn("px-1", !hasChildren && "@2xl/people:hidden")}>
								{hasChildren ? (view?.children ?? "Memberships") : "Membership"}
							</TableHead>
						)}
					</TableRow>
				</TableHeader>
				<TableBody data-agent-hidden>
					{rows.map((entry) => {
						const member = selected?.members.find((candidate) => candidate.person === entry.id);
						const visible = (structure: Structure): Structure[] =>
							entry.accounts.some((account) => account.structures.includes(structure.key))
								? [structure]
								: structure.children.flatMap(visible);
						const children = selected?.children.flatMap(visible) ?? [];
						const accounts = entry.accounts.filter(
							(account) => !selected || account.structures.includes(selected.key),
						);
						// The list of members with an account to connect says which account that is.
						const missing = exception === "members-without-account" ? (entry.toConnect ?? []) : [];
						const toConnect =
							missing.length === 0 ? null : (
								<span className="block text-xs font-normal wrap-anywhere whitespace-normal text-muted-foreground">
									Not connected:{" "}
									{andList.format(
										missing.map(({ tool, host }) =>
											host === undefined ? tool.name : `${tool.name} on ${host}`,
										),
									)}
								</span>
							);
						return (
							<TableRow key={entry.id} variant={entry.id === current ? "highlighted" : "default"}>
								<TableHead scope="row" variant="body" className="ps-0 pe-1">
									<PersonRow
										person={entry}
										isYou={entry.isYou}
										link={<WorkLevelLink level={personLevel(entry.id)} />}
										detail={
											(accounts.length > 0 || toConnect !== null) && (
												<span className={all ? "@md/people:sr-only" : undefined}>
													<AccountLine accounts={accounts} name={entry.name} query={query} />
													{toConnect}
												</span>
											)
										}
									/>
								</TableHead>
								{all && (
									<TableCell className="hidden px-1 @md/people:table-cell">
										<AccountLine accounts={accounts} query={query} />
										{toConnect}
									</TableCell>
								)}
								{roles && (
									<TableCell className="px-1">
										{entry.workspaceRole && WORKSPACE_ROLE_LABELS[entry.workspaceRole]}
									</TableCell>
								)}
								{columns.map((column) => (
									<TableCell
										key={column.title}
										className="hidden px-1 wrap-anywhere whitespace-normal @2xl/people:table-cell"
									>
										{member && selected && column.text(member, selected)}
									</TableCell>
								))}
								{(hasChildren || membership) && (
									<TableCell className={cn("px-1", !hasChildren && "@2xl/people:hidden")}>
										{selected && member && (
											<div className="flex flex-wrap gap-x-3 wrap-anywhere whitespace-normal empty:hidden @2xl/people:hidden">
												{membershipDetails(selected, member)}
											</div>
										)}
										{hasChildren && (
											<div className="@container/structures">
												<ChildStructures structures={children} entry={entry} />
											</div>
										)}
									</TableCell>
								)}
							</TableRow>
						);
					})}
				</TableBody>
				{more?.isLoadingMore === true && (
					<TableSkeleton
						columns={[
							"w-36",
							...(all ? [{ width: "w-28", className: "hidden @md/people:table-cell" }] : []),
							...(roles ? ["w-20"] : []),
							...columns.map(() => ({ width: "w-20", className: "hidden @2xl/people:table-cell" })),
							...(hasChildren || membership
								? [{ width: "w-28", className: cn(!hasChildren && "@2xl/people:hidden") }]
								: []),
						]}
						rows={LOADING_MORE_ROWS}
						lines={2}
						continues
					/>
				)}
			</Table>
			{more && <LoadMore {...more} items="more people" loadOnPress />}
		</>
	);
}

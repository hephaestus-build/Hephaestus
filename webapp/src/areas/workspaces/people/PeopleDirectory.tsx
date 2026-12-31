import { lazyRouteComponent, useSearch } from "@tanstack/react-router";
import { cn } from "cn";
import { ChevronLeftIcon, XIcon } from "lucide-react";
import { Suspense, type ReactNode } from "react";
import type { PersonAutomatedBy } from "@/api/types.gen";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PersonAvatar } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import { DrawerBody, DrawerClose, DrawerHeader, DrawerTitle } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
	TableSkeleton,
} from "@/components/ui/table";
import type { LibraryAdapter } from "@/integrations/define-integration";
import { personLevel, structureLevel } from "@/integrations/levels/level-kinds";
import { LevelLoading } from "@/integrations/levels/LevelStates";
import { PersonRow } from "@/integrations/levels/PersonRow";
import { StructureRow } from "@/integrations/levels/StructureRow";
import { useWorkTrail } from "@/integrations/levels/work-trail";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { WorkLevelStack } from "@/integrations/levels/WorkLevelStack";
import { allPlaces, type PeoplePlace } from "@/integrations/places/people";
import { Where, StructurePicture } from "@/integrations/places/Where";
import type { LoadState } from "@/lib/panel-state";
import { WORKSPACE_ROLE_LABELS, type WorkspaceRole } from "@/lib/workspace-roles";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";
import { MembersNotVisible, membershipDetails } from "./membership-details";
import { peopleKinds, peopleStack } from "./people-address";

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
	/** Only workspace admins get it. */
	hidden?: boolean;
	accounts: {
		key: string;
		tool: LibraryAdapter;
		login: string;
		host?: string;
		href?: string;
		places: string[];
		automated: boolean;
		automatedBy?: PersonAutomatedBy;
	}[];
}
export interface DirectoryData {
	places: PeoplePlace[];
	people: DirectoryEntry[];
}
export interface DirectoryView {
	place?: string;
	person?: string;
	q?: string;
}
interface Props {
	/** What a workspace admin can set on a person. */
	adminControls?: (person: DirectoryEntry) => ReactNode;
	/** What a workspace admin can set on a team or group. */
	setup?: (place: PeoplePlace) => ReactNode;
	retryRef?: React.Ref<HTMLButtonElement>;
	personStates?: ReadonlyMap<string, LoadState>;
	placeRoster: (placeKey: string) => ReactNode;
	visiblePeople?: DirectoryEntry[];
	state?: LoadState;
	data: DirectoryData;
	more?: MorePages;
	view: DirectoryView;
	onChange: (view: DirectoryView) => void;
	workspaceSlug: string;
}

function Places({ places, entry }: { places: PeoplePlace[]; entry: DirectoryEntry }) {
	const shown = places.slice(0, 4);
	return (
		<div className="grid min-w-0 grid-cols-[minmax(0,1fr)_auto] items-center gap-2 @min-[18rem]/places:grid-cols-[repeat(2,minmax(0,1fr))_1.75rem] @min-[29rem]/places:grid-cols-[repeat(3,minmax(0,1fr))_1.75rem] @min-[39rem]/places:grid-cols-[repeat(4,minmax(0,1fr))_1.75rem]">
			{shown.map((place, index) => {
				const membership = place.members.find((member) => member.person === entry.id);
				const child = place.children.find((candidate) =>
					entry.accounts.some((account) => account.places.includes(candidate.key)),
				);
				const secondary = membership?.roleName ?? child?.name;
				return (
					<div
						key={place.key}
						className={cn(
							"min-w-0 only:col-span-full",
							[
								undefined,
								"hidden @min-[18rem]/places:block",
								"hidden @min-[29rem]/places:block",
								"hidden @min-[39rem]/places:block",
							][index],
						)}
					>
						<StructureRow
							structure={place}
							link={
								<WorkLevelLink
									level={structureLevel(place.key)}
									aria-label={`${place.tool.name} ${place.name}`}
								/>
							}
							detail={secondary}
						/>
					</div>
				);
			})}
			{places.length > 1 && (
				<InlineLink
					tone="muted"
					size="xs"
					render={<WorkLevelLink level={personLevel(entry.id)} />}
					className={cn(
						"shrink-0",
						places.length === 2 && "@min-[18rem]/places:hidden",
						places.length === 3 && "@min-[29rem]/places:hidden",
						places.length === 4 && "@min-[39rem]/places:hidden",
					)}
				>
					<span className="@min-[18rem]/places:hidden">+{places.length - 1}</span>
					{places.length > 2 && (
						<span className="hidden @min-[18rem]/places:inline @min-[29rem]/places:hidden">
							+{places.length - 2}
						</span>
					)}
					{places.length > 3 && (
						<span className="hidden @min-[29rem]/places:inline @min-[39rem]/places:hidden">
							+{places.length - 3}
						</span>
					)}
					{places.length > 4 && (
						<span className="hidden @min-[39rem]/places:inline">+{places.length - 4}</span>
					)}
					<span className="sr-only"> more memberships for {entry.name}</span>
				</InlineLink>
			)}
		</div>
	);
}

type PeopleEntry = ReturnType<typeof peopleStack>[number];

/** Search for a person by name or account. Filter by membership and open a row to see the person's roles. */
export function PeopleDirectory({
	adminControls,
	setup,
	retryRef,
	personStates,
	placeRoster,
	visiblePeople,
	state,
	data,
	more,
	view,
	onChange,
	workspaceSlug,
}: Props) {
	const places = allPlaces(data.places);
	const selected = places.find((place) => place.key === view.place);
	const subject = data.people.find((entry) => entry.id === view.person);
	const definition = selected?.tool.people?.places.get(selected.kind);
	const choose = (place?: string) => onChange({ ...view, place, person: undefined });
	const back = () => onChange({ ...view, person: undefined });
	const rows = visiblePeople ?? data.people;
	const invalid = view.place !== undefined && !selected;
	const path = selected && places.find((place) => place.children.includes(selected));
	const search = useSearch({ strict: false });
	const stack = peopleStack(search);
	const controls = useDetailStack();
	const current = stack[0]?.kind === "person" ? stack[0].id : undefined;
	const peopleById = new Map(data.people.map((person) => [person.id, person]));
	const placeByKey = new Map(places.map((place) => [place.key, place]));
	const labelOf = (entry: PeopleEntry) =>
		entry.kind === "person"
			? (peopleById.get(entry.id)?.name ?? "Person")
			: (placeByKey.get(entry.id)?.name ?? "Unavailable");
	const { trail, backTo } = useWorkTrail(peopleKinds);
	const levels = (
		<WorkLevelStack
			stack={stack}
			onClose={controls.close}
			pageLabel={subject?.name ?? "People"}
			labelOf={labelOf}
			trail={trail.map((entry) => {
				const person = entry.kind === "person" ? peopleById.get(entry.id) : undefined;
				const place = entry.kind === "structure" ? placeByKey.get(entry.id) : undefined;
				return {
					label: labelOf(entry),
					personal: entry.kind === "person",
					mark: person ? (
						<PersonAvatar person={person} size="sm" />
					) : (
						place && <StructurePicture structure={place} />
					),
				};
			})}
			onBackTo={backTo}
			levels={{
				structure: (entry, at) => {
					const place = placeByKey.get(entry.id);
					return (
						<Suspense fallback={<LoadingDrawer nested={at.nested} title="Membership" />}>
							<StructureDrawer
								setup={place?.tool.people?.places.get(place.kind)?.hides === true && setup?.(place)}
								{...at}
								structure={place}
								onSelect={choose}
								places={places}
								roster={place?.membersVisible === true ? placeRoster(place.key) : undefined}
							/>
						</Suspense>
					);
				},
				person: (entry, at) => {
					const person = peopleById.get(entry.id);
					const parent = at.context.structure;
					const context = parent === undefined ? undefined : placeByKey.get(parent);
					const index = at.nested || subject ? -1 : rows.findIndex((row) => row.id === entry.id);
					return (
						<Suspense fallback={<LoadingDrawer nested={at.nested} title="Person" />}>
							<PersonDrawer
								access={person && adminControls?.(person)}
								{...at}
								person={person}
								state={personStates?.get(entry.id)}
								places={data.places}
								selected={context ?? selected}
								previous={rows[index - 1]}
								next={index >= 0 ? rows[index + 1] : undefined}
								workspaceSlug={workspaceSlug}
								query={view.q}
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
						access={subject && adminControls?.(subject)}
						person={subject}
						places={data.places}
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
						data.places.length > 0 && "@3xl/where:grid-cols-[13rem_minmax(0,1fr)] @5xl/where:gap-9",
					)}
				>
					{data.places.length > 0 && (
						<Where places={data.places} value={view.place} onChange={choose} />
					)}
					{invalid ? (
						<div className="space-y-3">
							<p>Unavailable</p>
							<InlineLink onClick={() => choose()}>Back to People</InlineLink>
						</div>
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
								<MembersNotVisible />
							) : (
								<>
									<FilterToolbar
										hasFilter={view.q !== undefined || view.place !== undefined}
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
									</FilterToolbar>
									<PeopleTable
										retryRef={retryRef}
										state={state}
										query={view.q}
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
	selected: PeoplePlace | undefined,
	rows: DirectoryEntry[],
	showWorkspaceRole: boolean,
) {
	const view = selected?.tool.people?.places.get(selected.kind);
	const columns =
		selected && view
			? view.columns.filter((column) =>
					selected.members.some((member) => column.text(member, selected) !== undefined),
				)
			: [];
	const all = selected === undefined;
	const roles = all && showWorkspaceRole && rows.some((row) => row.workspaceRole !== undefined);
	const hasPlaces =
		selected !== undefined && allPlaces(selected.children).some((child) => child.membersVisible);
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
						(hasPlaces || membership) && "w-[48%]",
						hasPlaces && "@2xl/people:w-[32%]",
						!hasPlaces && "@2xl/people:w-auto",
					),
				},
				...columns.map((column) => ({
					width: column.title === "Role" ? "7.5rem" : null,
					className: "hidden @2xl/people:table-column",
				})),
			];
	if (hasPlaces || membership) {
		widths.push({
			width: null,
			className: cn(
				!hasPlaces && "@2xl/people:hidden",
				columns.length > 1 && hasPlaces && "@2xl/people:w-[25%]",
			),
		});
	}
	return { view, columns, all, roles, hasPlaces, membership, widths };
}

export function PeopleTable({
	retryRef,
	state,
	query,
	rows,
	showWorkspaceRole = false,
	selected,
	current,
	more,
}: {
	retryRef?: Props["retryRef"];
	state?: LoadState;
	query?: string;
	rows: DirectoryEntry[];
	showWorkspaceRole?: boolean;
	selected?: PeoplePlace;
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
				<EmptyState
					variant="plain"
					title={(query?.trim() ?? "") === "" ? "No people" : "No matching people"}
				/>
			</>
		);
	}
	const { view, columns, all, roles, hasPlaces, membership, widths } = peopleColumns(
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
						{(hasPlaces || membership) && (
							<TableHead scope="col" className={cn("px-1", !hasPlaces && "@2xl/people:hidden")}>
								{hasPlaces ? (view?.children ?? "Memberships") : "Membership"}
							</TableHead>
						)}
					</TableRow>
				</TableHeader>
				<TableBody data-agent-hidden>
					{rows.map((entry) => {
						const member = selected?.members.find((candidate) => candidate.person === entry.id);
						const visible = (place: PeoplePlace): PeoplePlace[] =>
							entry.accounts.some((account) => account.places.includes(place.key))
								? [place]
								: place.children.flatMap(visible);
						const children = selected?.children.flatMap(visible) ?? [];
						const accounts = entry.accounts.filter(
							(account) => !selected || account.places.includes(selected.key),
						);
						return (
							<TableRow key={entry.id} variant={entry.id === current ? "highlighted" : "default"}>
								<TableHead scope="row" variant="body" className="ps-0 pe-1">
									<PersonRow
										person={entry}
										isYou={entry.isYou}
										link={<WorkLevelLink level={personLevel(entry.id)} />}
										detail={
											accounts.length > 0 && (
												<span className={all ? "@md/people:sr-only" : undefined}>
													<AccountLine accounts={accounts} name={entry.name} query={query} />
												</span>
											)
										}
									/>
								</TableHead>
								{all && (
									<TableCell className="hidden px-1 @md/people:table-cell">
										<AccountLine accounts={accounts} query={query} />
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
								{(hasPlaces || membership) && (
									<TableCell className={cn("px-1", !hasPlaces && "@2xl/people:hidden")}>
										{selected && member && (
											<div className="flex flex-wrap gap-x-3 wrap-anywhere whitespace-normal empty:hidden @2xl/people:hidden">
												{membershipDetails(selected, member)}
											</div>
										)}
										{hasPlaces && (
											<div className="@container/places">
												<Places places={children} entry={entry} />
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
							...(hasPlaces || membership
								? [{ width: "w-28", className: cn(!hasPlaces && "@2xl/people:hidden") }]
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

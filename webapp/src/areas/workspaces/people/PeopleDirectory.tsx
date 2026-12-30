import { Link, useSearch } from "@tanstack/react-router";
import { cn } from "cn";
import { ChevronRightIcon, ChevronUpIcon, ChevronDownIcon, ExpandIcon } from "lucide-react";
import { useRef, type ReactNode } from "react";
import type { WorkspaceMembership } from "@/api/types.gen";
import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { levelPathAt } from "@/components/patterns/details/drawer/level-path";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PersonAvatar } from "@/components/ui/avatar";
import { buttonVariants } from "@/components/ui/button";
import { DrawerBody } from "@/components/ui/drawer";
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
import { Toggle } from "@/components/ui/toggle";
import type { LibraryAdapter } from "@/integrations/define-integration";
import { levelContextAt, personLevel, placeLevel } from "@/integrations/levels/level-kinds";
import type { WorkViewer } from "@/integrations/levels/work-viewer";
import { allPlaces, type PeoplePlace, type PlaceMembership } from "@/integrations/places/people";
import { Where, PlacePicture } from "@/integrations/places/Where";
import { settingsLink } from "@/lib/commands/settings-pages";
import { useFocusedShortcut } from "@/lib/keyboard-shortcuts";
import type { LoadState } from "@/lib/panel-state";
import { WORKSPACE_ROLE_LABELS } from "@/lib/workspace-roles";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";
import { peopleStack } from "./people-address";

export interface DirectoryEntry {
	id: string;
	name: string;
	avatarUrl?: string;
	accountId?: string;
	accounts: {
		key: string;
		tool: LibraryAdapter;
		login: string;
		host?: string;
		automated?: boolean;
		href?: string;
		places: string[];
	}[];
}
export interface DirectoryData {
	places: PeoplePlace[];
	people: DirectoryEntry[];
	linkAccount?: LibraryAdapter;
}
export interface DirectoryView {
	place?: string;
	person?: string;
	q?: string;
	changesOnly?: boolean;
}
interface Props {
	viewer: Exclude<WorkViewer, "visitor">;
	retryRef?: React.Ref<HTMLButtonElement>;
	personStates?: ReadonlyMap<string, LoadState>;
	placeRoster?: (placeKey: string, work: (entry: DirectoryEntry) => ReactNode) => ReactNode;
	visiblePeople?: DirectoryEntry[];
	state?: LoadState;
	data: DirectoryData;
	more?: MorePages;
	view: DirectoryView;
	onChange: (view: DirectoryView) => void;
	workspaceName: string;
	workspaceSlug: string;
	workHref: (view: DirectoryView) => string;
	readerAccountId?: string;
	manage?: (place: PeoplePlace) => ReactNode;
	membershipRule?: (place: PeoplePlace) => ReactNode;
	access?: (entry: DirectoryEntry) => ReactNode;
	syncChanges?: ReadonlyMap<string, "add" | "remove">;
	workspaceAccess?: (accountId: string) =>
		| (Pick<WorkspaceMembership, "role" | "roleSource" | "leftAt"> & {
				through?: readonly string[];
		  })
		| undefined;
}

function Accounts({ entry, offer }: { entry: DirectoryEntry; offer?: LibraryAdapter }) {
	return (
		<div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-sm text-muted-foreground">
			{entry.accounts.map(({ tool, key, login, href, host, automated }) => (
				<InlineLink
					key={key}
					href={href}
					external={href !== undefined}
					tone="muted"
					size="sm"
					revealArrowOnIntent
					className="inline-flex min-w-0 items-center"
				>
					<tool.mark aria-hidden size={14} className="me-1" />
					<span className="me-1 font-medium text-foreground">{tool.name}</span>
					<bdi className="wrap-anywhere">
						{login}
						{host !== undefined && <> on {host}</>}
						{automated === true && " (automated)"}
					</bdi>
				</InlineLink>
			))}
			{offer && (
				<Link
					{...settingsLink("account", "connected-accounts")}
					className="underline-offset-2 hover:underline"
				>
					Connect your {offer.name} account
				</Link>
			)}
		</div>
	);
}

function Places({ places, entry }: { places: PeoplePlace[]; entry: DirectoryEntry }) {
	const shown = places.slice(0, 4);
	return (
		<div className="@container/places flex min-w-0 items-center gap-2">
			{shown.map((place, index) => {
				const membership = place.members.find((member) => member.person === entry.id);
				const child = place.children.find((candidate) =>
					entry.accounts.some((account) => account.places.includes(candidate.key)),
				);
				const secondary = membership?.roleName ?? child?.name;
				return (
					<InlineLink
						key={place.key}
						tone="action"
						render={<DetailStackLink entry={placeLevel(place.key)} />}

						className={cn(
							"min-w-0 flex-1 items-center",
							[
								"inline-flex",
								"hidden @min-[18rem]/places:inline-flex",
								"hidden @min-[29rem]/places:inline-flex",
								"hidden @min-[39rem]/places:inline-flex",
							][index],
						)}
					>
						<span className="hidden @min-[8rem]/places:inline-flex">
							<PlacePicture place={place} />
						</span>
						<span className="sr-only">{place.tool.name}</span>
						<span className="min-w-0 @min-[8rem]/places:ms-1">
							<span className="block truncate">{place.name}</span>
							{secondary !== undefined && (
								<span className="block truncate text-xs font-normal text-muted-foreground">
									{secondary}
								</span>
							)}
						</span>
					</InlineLink>
				);
			})}
			{places.length > 1 && (
				<InlineLink
					tone="muted"
					size="xs"
					render={<DetailStackLink entry={personLevel(entry.id)} />}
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

function details(place: PeoplePlace, member: PlaceMembership) {
	const columns = place.tool.people?.places.get(place.kind)?.columns ?? [];
	return columns.map((column) => {
		const value = column.text(member, place);
		return (
			value !== undefined && (
				<span className="text-sm text-muted-foreground" key={column.title}>
					{column.detail?.(value) ?? value}
				</span>
			)
		);
	});
}

function PersonPlace({
	root,
	selected,
	single,
	person,
}: {
	root: PeoplePlace;
	selected?: PeoplePlace;
	single: boolean;
	person: string;
}) {
	const membership = root.members.find((row) => row.person === person);
	const children = allPlaces(root.children).flatMap((place) => {
		const member = place.members.find((row) => row.person === person);
		return member ? [{ place, member }] : [];
	});
	children.sort((a, b) => Number(b.place === selected) - Number(a.place === selected));
	const view = root.tool.people?.places.get(root.kind);
	const noun = view?.children;
	const role = children[0]?.member.roleName;
	const shared =
		children.length > 1 &&
		role !== undefined &&
		noun !== undefined &&
		children.every(({ member }) => member.roleName === role);
	const first = children[0]?.member;
	const commonSource =
		first?.origin !== undefined &&
		children.length > 1 &&
		children.every(({ member }) => member.origin === first.origin && member.from === first.from);
	return (
		<section className={single ? "space-y-4 py-6" : "space-y-2 py-3"}>
			<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
				<h2 className="flex min-w-0 items-center gap-2">
					<InlineLink tone="action" render={<DetailStackLink entry={placeLevel(root.key)} />}>
						<PlacePicture place={root} size={single ? "lg" : "default"} />
						<span className="ms-1 font-semibold wrap-anywhere">
							{root.name}
							{single && view && (
								<span className="block text-xs font-normal text-muted-foreground">
									{root.tool.name} {view.name.toLowerCase()}
								</span>
							)}
						</span>
					</InlineLink>
					{root.href !== undefined && (
						<InlineLink external href={root.href} tone="muted">
							<span className="sr-only">
								Open {root.name} in {root.tool.name}
							</span>
						</InlineLink>
					)}
				</h2>
				{membership && details(root, membership)}
			</div>
			{children.length > 0 && (
				<div
					className={
						single
							? "flex flex-wrap items-baseline gap-x-4 gap-y-2 text-sm sm:ps-12"
							: "flex flex-wrap items-baseline gap-x-4 gap-y-1 text-sm sm:ps-11"
					}
				>
					{single && !shared && <span className="text-muted-foreground">{noun}</span>}
					{shared && (
						<span className="text-muted-foreground">
							{role} in {children.length} {noun.toLowerCase()}
						</span>
					)}
					{commonSource &&
						children[0] &&
						details(children[0].place, { person, origin: first.origin, from: first.from })}
					<ul className="flex flex-wrap gap-x-4 gap-y-1">
						{children.map(({ place, member }) => (
							<li className="flex flex-wrap items-baseline gap-x-2 gap-y-1" key={place.key}>
								<InlineLink
									tone="action"
									render={<DetailStackLink entry={placeLevel(place.key)} />}
								>
									{place.name}
								</InlineLink>
								{details(place, {
									...member,
									roleName: shared ? undefined : member.roleName,
									origin: commonSource ? undefined : member.origin,
								})}
							</li>
						))}
					</ul>
				</div>
			)}
		</section>
	);
}

const peopleCount = (n: number) => `${n} ${n === 1 ? "person" : "people"}`;

function syncLabel(additions: number, removals: number) {
	if (removals === 0) {
		return `Next sync adds ${peopleCount(additions)}`;
	}
	if (additions === 0) {
		return `Next sync removes ${peopleCount(removals)}`;
	}
	return `Next sync adds ${peopleCount(additions)} and removes ${peopleCount(removals)}`;
}

function personTitle(subject: DirectoryEntry) {
	return (
		<span className="flex items-center gap-3">
			<PersonAvatar person={subject} size="lg" />
			<bdi className="min-w-0 wrap-anywhere">{subject.name}</bdi>
		</span>
	);
}

function personGroups(places: PeoplePlace[], person: DirectoryEntry, selected?: PeoplePlace) {
	const groups = places.filter((root) =>
		allPlaces([root]).some((place) => place.members.some((member) => member.person === person.id)),
	);
	if (selected) {
		groups.sort(
			(a, b) =>
				Number(allPlaces([b]).includes(selected)) - Number(allPlaces([a]).includes(selected)),
		);
	}

	return groups;
}

/** Accounts come from the reader’s own response. A public identity has no workspace membership. */
export function PersonProfile({
	viewer,
	person,
	places,
	selected,
	offer,
	workspaceName,
	workspaceAccess,
	change,
	access,
}: Pick<Props, "workspaceAccess" | "access"> & {
	viewer: WorkViewer;
	workspaceName?: string;
	person: DirectoryEntry;
	places: PeoplePlace[];
	selected?: PeoplePlace;
	offer?: LibraryAdapter;
	change?: "add" | "remove";
}) {
	function workspaceRole(entry: DirectoryEntry) {
		if (entry.accountId === undefined) {
			return "No linked workspace account";
		}
		const membership = workspaceAccess?.(entry.accountId);
		if (!membership) {
			return "Role unavailable";
		}
		if (membership.leftAt !== null) {
			return "No access";
		}
		const role = WORKSPACE_ROLE_LABELS[membership.role];
		if (membership.roleSource === "PERSON") {
			return (
				<>
					{role} <span className="text-muted-foreground">· Set manually</span>
				</>
			);
		}
		if (membership.through && membership.through.length > 0) {
			return (
				<span>
					{role} through {membership.through.join(", ")}
				</span>
			);
		}
		return <span className="text-muted-foreground">{role}</span>;
	}
	const groups = viewer === "visitor" ? [] : personGroups(places, person, selected);
	const connect = viewer === "visitor" ? undefined : offer;
	const showAccounts = person.accounts.length > 0 || connect !== undefined;
	const showAccess = viewer === "admin" && workspaceAccess !== undefined;
	if (viewer === "visitor" && person.accounts.length === 0) {
		return null;
	}
	const single = groups.length === 1;
	return (
		<div className="space-y-5" data-agent-hidden>
			{showAccounts && (
				<section className="space-y-2">
					<h2 className="font-semibold">Accounts</h2>
					<Accounts entry={person} offer={connect} />
				</section>
			)}
			{!showAccounts && groups.length === 0 && !showAccess && (
				<p className="text-sm text-muted-foreground">No connected accounts</p>
			)}
			{groups.length > 0 && (
				<div className="divide-y border-t">
					{groups.map((root) => (
						<PersonPlace
							single={single}
							key={root.key}
							root={root}
							selected={selected}
							person={person.id}
						/>
					))}
				</div>
			)}
			{showAccess && (
				<section className="space-y-2 border-t pt-4">
					<h2 className="font-semibold">Workspace access</h2>
					<p className="text-sm">
						{workspaceName !== undefined && (
							<span className="text-muted-foreground">{workspaceName} · </span>
						)}
						{workspaceRole(person)}
					</p>
					{change && (
						<p className="text-sm">
							{change === "add"
								? "Next sync adds this person as a member"
								: "Next sync removes access"}
						</p>
					)}
					{person.accountId !== undefined && access?.(person)}
				</section>
			)}
		</div>
	);
}

type PeopleEntry = ReturnType<typeof peopleStack>[number];

/** Children are limited to what the route can show. A public contribution is not a membership. */
export function PlaceContents({
	viewer,
	placeRoster,
	place,
	people,
	work,
}: {
	viewer: WorkViewer;
	place: PeoplePlace;
	people: DirectoryEntry[];
	work: (entry: DirectoryEntry) => ReactNode;
	placeRoster?: Props["placeRoster"];
}) {
	const definition = place.tool.people?.places.get(place.kind);
	const members = new Set(place.members.map((member) => member.person));
	const rows = people.filter((person) => members.has(person.id));
	const showRoster = viewer !== "visitor" && (placeRoster !== undefined || rows.length > 0);
	if (!showRoster && place.children.length === 0) {
		return null;
	}
	return (
		<div className="space-y-6">
			{place.children.length > 0 && (
				<section className="space-y-2">
					<h3 className="font-semibold">{definition?.children ?? place.tool.name}</h3>
					<ul className="grid gap-x-4 gap-y-1 @md/drawer-body:grid-cols-2">
						{place.children.map((child) => (
							<li key={child.key} className="min-w-0">
								<InlineLink
									className="inline-flex min-h-9 items-center"
									tone="action"
									render={<DetailStackLink entry={placeLevel(child.key)} />}
								>
									<PlacePicture place={child} />
									<bdi className="min-w-0 wrap-anywhere">{child.name}</bdi>
								</InlineLink>
							</li>
						))}
					</ul>
				</section>
			)}
			{showRoster && (
				<section className="@container/people space-y-2">
					<h3 className="font-semibold">People</h3>
					{placeRoster?.(place.key, work) ?? (
						<PeopleTable rows={rows} places={place.children} selected={place} work={work} />
					)}
				</section>
			)}
		</div>
	);
}

function PersonLevel({
	person,
	path,
	nested,
	children,
	actions,
	previous,
	next,
}: {
	person: DirectoryEntry;
	path: LevelPath;
	nested: boolean;
	children: ReactNode;
	actions: ReactNode;
	previous?: DirectoryEntry;
	next?: DirectoryEntry;
}) {
	const region = useRef<HTMLDivElement>(null);
	const up = useRef<HTMLAnchorElement>(null);
	const down = useRef<HTMLAnchorElement>(null);
	useFocusedShortcut(region, previous ? "ArrowUp" : null, () => up.current?.click(), {
		allowInInput: false,
	});
	useFocusedShortcut(region, next ? "ArrowDown" : null, () => down.current?.click(), {
		allowInInput: false,
	});
	return (
		<div className="contents" data-agent-hidden ref={region}>
			<LevelHeader
				path={path}
				nested={nested}
				current="Person"
				title={person.name}
				mark={<PersonAvatar person={person} size="lg" />}
				aside={
					<div className="flex items-center gap-2">
						{previous && (
							<DetailStackLink
								ref={up}
								entry={personLevel(previous.id)}
								swap
								aria-label="Previous person"
								className={buttonVariants({ size: "icon-sm", variant: "ghost" })}
							>
								<ChevronUpIcon aria-hidden />
							</DetailStackLink>
						)}
						{next && (
							<DetailStackLink
								ref={down}
								entry={personLevel(next.id)}
								swap
								aria-label="Next person"
								className={buttonVariants({ size: "icon-sm", variant: "ghost" })}
							>
								<ChevronDownIcon aria-hidden />
							</DetailStackLink>
						)}
						{actions}
					</div>
				}
			/>
			<DrawerBody className="pt-2">{children}</DrawerBody>
		</div>
	);
}

export function PeopleDirectory({
	viewer,
	retryRef,
	personStates,
	placeRoster,
	visiblePeople,
	state,
	data,
	more,
	view,
	onChange,
	workHref,
	workspaceName,
	workspaceSlug,
	membershipRule,
	readerAccountId,
	manage,
	access,
	syncChanges,
	workspaceAccess,
}: Props) {
	const places = allPlaces(data.places);
	const selected = places.find((place) => place.key === view.place);
	const subject = data.people.find((entry) => entry.id === view.person);
	const definition = selected?.tool.people?.places.get(selected.kind);
	const choose = (place?: string) => onChange({ place });
	const work = (entry?: DirectoryEntry, place?: string) => (
		<InlineLink
			tone="action"
			href={workHref({ place: place ?? view.place, person: entry?.id })}
			aria-label={entry ? `Work by ${entry.name}` : undefined}
		>
			Work
			<ChevronRightIcon size={14} aria-hidden />
		</InlineLink>
	);
	const missing = (entry: DirectoryEntry) =>
		readerAccountId !== undefined && readerAccountId === entry.accountId
			? data.linkAccount
			: undefined;
	const back = () => onChange({ ...view, person: undefined });
	const changeFor = (entry: DirectoryEntry) =>
		viewer === "admin" && workspaceAccess ? syncChanges?.get(entry.id) : undefined;
	function profile(person: DirectoryEntry, context?: PeoplePlace) {
		return (
			<PersonProfile
				viewer={viewer}
				person={person}
				places={data.places}
				selected={context ?? selected}
				offer={missing(person)}
				workspaceName={workspaceName}
				workspaceAccess={workspaceAccess}
				change={changeFor(person)}
				access={access}
			/>
		);
	}
	const matches = visiblePeople ?? data.people;
	const additions = matches.filter((entry) => changeFor(entry) === "add").length;
	const removals = matches.filter((entry) => changeFor(entry) === "remove").length;
	const hasChanges = additions + removals > 0;
	const changesOnly =
		viewer === "admin" &&
		view.changesOnly === true &&
		workspaceAccess !== undefined &&
		syncChanges !== undefined;
	const rows = changesOnly ? matches.filter((entry) => changeFor(entry) !== undefined) : matches;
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
	const pathAt = levelPathAt(stack, { pageLabel: subject?.name ?? "People", labelOf });
	const levels = (
		<DetailDrawerStack stack={stack} onClose={controls.close}>
			{(entry, level) => {
				const at = { nested: level.nested, path: pathAt(level) };
				if (entry.kind === "place") {
					const place = placeByKey.get(entry.id);
					if (!place) {
						return (
							<div className="contents" data-agent-hidden>
								<LevelHeader {...at} current="Unavailable" />
							</div>
						);
					}
					const kind = place.tool.people?.places.get(place.kind)?.name ?? place.tool.name;
					return (
						<div className="contents" data-agent-hidden>
							<LevelHeader
								{...at}
								current={kind}
								title={place.name}
								mark={<PlacePicture place={place} size="lg" />}
								description={place.tool.name}
								aside={
									<div className="flex flex-wrap items-center gap-x-4 gap-y-2 text-sm">
										{work(undefined, place.key)}
										<InlineLink onClick={() => choose(place.key)}>
											Show only this {kind.toLowerCase()}
										</InlineLink>
										{place.href !== undefined && (
											<InlineLink href={place.href} external>
												Open in {place.tool.name}
											</InlineLink>
										)}
									</div>
								}
							/>
							<DrawerBody className="@container/drawer-body pt-2">
								<PlaceContents
									viewer={viewer}
									placeRoster={placeRoster}
									people={data.people}
									place={place}
									work={(person) => work(person, place.key)}
								/>
							</DrawerBody>
						</div>
					);
				}
				const person = peopleById.get(entry.id);
				if (!person) {
					const read = personStates?.get(entry.id);
					return (
						<div className="contents" data-agent-hidden>
							<LevelHeader
								{...at}
								current={read?.status === "loading" ? "Person" : "Person unavailable"}
								loading={read?.status === "loading"}
							/>
							{read?.status === "error" && (
								<DrawerBody>
									<QueryErrorAlert title="Couldn’t load this person" {...read} />
								</DrawerBody>
							)}
						</div>
					);
				}
				const parent = levelContextAt(stack, level.depth).place;
				const context = parent === undefined ? undefined : placeByKey.get(parent);
				const index = level.nested || subject ? -1 : rows.findIndex((row) => row.id === person.id);
				return (
					<PersonLevel
						{...at}
						person={person}
						previous={rows[index - 1]}
						next={index >= 0 ? rows[index + 1] : undefined}
						actions={
							<>
								{work(person, context?.key)}
								<Link
									to="/w/$workspaceSlug/people/$personId"
									params={{ workspaceSlug, personId: person.id }}
									search={{ place: context?.key ?? view.place, q: view.q }}
									aria-label="Open as page"
									className={buttonVariants({ size: "icon-sm", variant: "ghost" })}
								>
									<ExpandIcon aria-hidden />
								</Link>
							</>
						}
					>
						{profile(person, context)}
					</PersonLevel>
				);
			}}
		</DetailDrawerStack>
	);
	if (subject) {
		const single = personGroups(data.places, subject, selected).length === 1;
		return (
			<div
				data-agent-hidden
				className={
					single ? "mx-auto w-full max-w-xl space-y-8" : "mx-auto w-full max-w-3xl space-y-5"
				}
			>
				<PageHeader
					back={<PageBackLink onClick={back}>Back to People</PageBackLink>}
					title={personTitle(subject)}
					actions={work(subject)}
				/>
				{profile(subject)}
				{levels}
			</div>
		);
	}
	if (view.person !== undefined) {
		const read = personStates?.get(view.person);
		return (
			<>
				<PageHeader
					title={read?.status === "loading" ? "Loading person…" : "Person unavailable"}
					back={<PageBackLink onClick={back}>Back to People</PageBackLink>}
				/>
				{read?.status === "error" && (
					<QueryErrorAlert title="Couldn’t load this person" {...read} />
				)}
			</>
		);
	}
	return (
		<>
			<div className="@container/where space-y-4">
				<div className="grid items-start gap-5 @3xl/where:grid-cols-[13rem_minmax(0,1fr)] @5xl/where:gap-9">
					<Where places={data.places} value={view.place} onChange={choose} />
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
										<InlineLink render={<DetailStackLink entry={placeLevel(path.key)} />}>
											{path.name}
										</InlineLink>
									)}
									<div className="flex flex-wrap items-center gap-3">
										<PlacePicture place={selected} size="lg" />
										<div className="min-w-0 grow basis-32">
											<h2 className="text-lg font-semibold wrap-anywhere">
												<InlineLink
													tone="inherit"
													render={<DetailStackLink entry={placeLevel(selected.key)} />}
												>
													{selected.name}
												</InlineLink>
											</h2>
											<div className="flex flex-wrap items-center gap-1 text-xs text-muted-foreground">
												<selected.tool.mark aria-hidden size={14} />
												{selected.tool.name} {definition?.name.toLowerCase()}
											</div>
										</div>
										<div className="flex flex-wrap items-center gap-3">
											{work()}
											{viewer === "admin" && manage?.(selected)}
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
													render={<DetailStackLink entry={placeLevel(child.key)} />}
												>
													{child.name}
												</InlineLink>
											))}
										</div>
									)}
								</div>
							)}
							{viewer === "admin" && selected && membershipRule?.(selected)}
							<SearchInput
								aria-label="Search people"
								placeholder="Search names and accounts"
								className="max-w-sm"
								value={view.q ?? ""}
								maxLength={200}
								onValueChange={(q) => onChange({ ...view, person: undefined, q: q || undefined })}
							/>
							{(changesOnly || hasChanges) && (
								<div data-agent-hidden>
									<Toggle
										variant="quiet"
										size="sm"
										pressed={changesOnly}
										onPressedChange={(pressed) =>
											onChange({ ...view, changesOnly: pressed || undefined })
										}
									>
										{hasChanges ? syncLabel(additions, removals) : "Changes at next sync"}
									</Toggle>
								</div>
							)}
							<PeopleTable
								retryRef={retryRef}
								state={state}
								query={view.q}
								rows={rows}
								places={data.places}
								selected={selected}
								current={current}
								work={work}
								more={more}
							/>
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
	name: string;
	query?: string;
}) {
	const term = query?.trim().toLowerCase() ?? "";
	const primary = accounts.find(({ login }) => login.toLowerCase().includes(term)) ?? accounts[0];
	if (!primary) {
		return null;
	}
	const others = accounts.filter((account) => account !== primary);
	const { tool, login, automated, host } = primary;
	return (
		<span className="@container/accounts flex items-center gap-1 text-xs font-normal text-muted-foreground">
			<tool.mark aria-hidden size={14} className="shrink-0" />
			<span className="sr-only">{tool.name}</span>
			<span className={login === name ? "sr-only" : "truncate"}>
				{login !== name && login}
				{host !== undefined &&
					(others.length > 0 ? <span className="sr-only"> on {host}</span> : <> on {host}</>)}
				{automated === true && " (automated)"}
			</span>
			{others.slice(0, 3).map((account) => (
				<span key={account.key} className="shrink-0 @max-[10rem]/accounts:sr-only">
					<account.tool.mark aria-hidden size={14} />
					<span className="sr-only">
						{account.tool.name} {account.login}
						{account.host !== undefined && <> on {account.host}</>}
						{account.automated === true && " (automated)"}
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

export function PeopleTable({
	retryRef,
	state,
	query,
	rows,
	places,
	selected,
	current,
	work,
	more,
}: {
	retryRef?: Props["retryRef"];
	state?: LoadState;
	query?: string;
	rows: DirectoryEntry[];
	places: PeoplePlace[];
	selected?: PeoplePlace;
	current?: string;
	work: (entry: DirectoryEntry) => ReactNode;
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
				<TableSkeleton columns={["w-36", "w-28", null]} lines={2} rows={8} />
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
				<p className="text-sm text-muted-foreground">
					{(query?.trim() ?? "") === "" ? "No people" : "No matching people"}
				</p>
			</>
		);
	}
	const view = selected?.tool.people?.places.get(selected.kind);
	const columns =
		selected && view
			? view.columns.filter((column) =>
					selected.members.some((member) => column.text(member, selected) !== undefined),
				)
			: [];
	const hasPlaces = !selected || selected.children.length > 0;
	const membership = columns.length > 0;
	return (
		<>
			{refresh}
			<Table aria-label="People" aria-busy={more?.isLoadingMore} className="table-fixed">
				<TableHeader>
					<TableRow>
						<TableHead scope="col" className={cn("ps-0", membership && "@2xl/people:w-[26%]")}>
							Person<span className="hidden @md/people:inline"> and accounts</span>
						</TableHead>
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
							<TableHead
								scope="col"
								className={cn(
									"w-[38%] px-1 @md/people:w-[52%]",
									!hasPlaces && "@2xl/people:hidden",
									!membership && "@2xl/people:w-[60%] @4xl/people:w-[65%]",
									membership && hasPlaces && "@2xl/people:w-[23%]",
								)}
							>
								{hasPlaces ? (view?.children ?? "Memberships") : "Membership"}
							</TableHead>
						)}
						<TableHead scope="col" className="w-14 px-0 @md/people:w-20">
							<span className="sr-only">Work</span>
						</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody data-agent-hidden>
					{rows.map((entry) => {
						const member = selected?.members.find((candidate) => candidate.person === entry.id);
						const visible = (place: PeoplePlace): PeoplePlace[] =>
							entry.accounts.some((account) => account.places.includes(place.key))
								? [place]
								: place.children.flatMap(visible);
						const roots = (selected?.children ?? places).flatMap(visible);
						const providers = new Set<string>();
						const first = roots.filter((place) => {
							if (providers.has(place.tool.provider)) {
								return false;
							}
							providers.add(place.tool.provider);
							return true;
						});
						const ordered = [...first, ...roots.filter((place) => !first.includes(place))];
						const accounts = entry.accounts.filter(
							(account) => !selected || account.places.includes(selected.key),
						);
						return (
							<TableRow key={entry.id} variant={entry.id === current ? "highlighted" : "default"}>
								<TableHead scope="row" variant="body" className="ps-0 pe-1 @sm/people:py-2">
									<div className="flex min-w-0 items-center gap-2">
										<PersonAvatar person={entry} size="lg" className="hidden @sm/people:flex" />
										<InlineLink
											className="block w-full min-w-0"
											tone="action"
											render={<DetailStackLink entry={personLevel(entry.id)} />}
										>
											<bdi className="block truncate">{entry.name}</bdi>
											<AccountLine accounts={accounts} name={entry.name} query={query} />
										</InlineLink>
									</div>
								</TableHead>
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
												{details(selected, member)}
											</div>
										)}
										{hasPlaces && <Places places={ordered} entry={entry} />}
									</TableCell>
								)}
								<TableCell className="px-0 text-end">{work(entry)}</TableCell>
							</TableRow>
						);
					})}
				</TableBody>
				{more?.isLoadingMore === true && (
					<TableSkeleton
						columns={["w-36", ...columns.map(() => "w-20"), ...(hasPlaces ? ["w-28"] : []), null]}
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

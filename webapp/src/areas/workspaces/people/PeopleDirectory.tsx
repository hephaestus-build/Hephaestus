import { Link } from "@tanstack/react-router";
import { ChevronRightIcon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";
import type { WorkspaceMembership } from "@/api/types.gen";
import {
	DetailBoundary,
	type DetailAddress,
	type DetailView,
	useDetailLink,
	useSelectedDetailPath,
} from "@/components/patterns/details/DetailBoundary";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { PersonAvatar } from "@/components/ui/avatar";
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
import { Tooltip, TooltipTrigger, TooltipContent } from "@/components/ui/tooltip";
import type { LibraryAdapter } from "@/integrations/define-integration";
import { allPlaces, type PeoplePlace, type PlaceMembership } from "@/integrations/places/people";
import { Where, PlacePicture } from "@/integrations/places/Where";
import { settingsLink } from "@/lib/commands/settings-pages";
import { WORKSPACE_ROLE_LABELS } from "@/lib/workspace-roles";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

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
	where?: string;
	person?: string;
	q?: string;
	changesOnly?: boolean;
}
interface Props {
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
					Link your {offer.name} account
				</Link>
			)}
		</div>
	);
}

function Places({
	places,
	choose,
	link,
}: {
	places: PeoplePlace[];
	choose: (key: string) => void;
	link: ReactElement;
}) {
	return (
		<div className="@container/places flex items-center gap-2 @md/people:gap-3">
			{places.slice(0, 2).map((place) => (
				<Tooltip key={place.key}>
					<TooltipTrigger
						render={
							<InlineLink
								className="min-w-0"
								tone="action"
								onClick={() => choose(place.key)}
								aria-label={`${place.tool.name} ${place.name}`}
							/>
						}
					>
						<PlacePicture place={place} />
						<span className="ms-1 hidden truncate text-xs @min-[15rem]/places:inline">
							{place.name}
						</span>
					</TooltipTrigger>
					<TooltipContent>{place.name}</TooltipContent>
				</Tooltip>
			))}
			{places.length > 2 && (
				<InlineLink tone="muted" size="xs" render={link}>
					+{places.length - 2}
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
	choose,
}: {
	root: PeoplePlace;
	selected?: PeoplePlace;
	single: boolean;
	person: string;
	choose: (key: string) => void;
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
					<InlineLink tone="action" onClick={() => choose(root.key)}>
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
								<InlineLink tone="action" onClick={() => choose(place.key)}>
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
	return `Next sync adds ${peopleCount(additions)} and removes ${removals}`;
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

function PersonProfile({
	person,
	places,
	selected,
	choose,
	offer,
	workspaceName,
	workspaceAccess,
	change,
	access,
}: Pick<Props, "workspaceName" | "workspaceAccess" | "access"> & {
	person: DirectoryEntry;
	places: PeoplePlace[];
	selected?: PeoplePlace;
	choose: (key: string) => void;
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
	const groups = personGroups(places, person, selected);
	const single = groups.length === 1;
	return (
		<div className="space-y-5" data-agent-hidden>
			{person.accounts.length > 0 || offer ? (
				<section className="space-y-2">
					<h2 className="font-semibold">Accounts</h2>
					<Accounts entry={person} offer={offer} />
				</section>
			) : (
				<p className="text-sm text-muted-foreground">No accounts to show</p>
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
							choose={choose}
						/>
					))}
				</div>
			)}
			{workspaceAccess && (
				<section className="space-y-2 border-t pt-4">
					<h2 className="font-semibold">Workspace access</h2>
					<p className="text-sm">
						<span className="text-muted-foreground">{workspaceName} · </span>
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

export function PeopleDirectory({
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
	const selected = places.find((place) => place.key === view.where);
	const subject = data.people.find((entry) => entry.id === view.person);
	const definition = selected?.tool.people?.places.get(selected.kind);
	const choose = (where?: string) => onChange({ where });
	const work = (entry?: DirectoryEntry) => (
		<InlineLink
			tone="action"
			href={workHref({ where: view.where, person: entry?.id })}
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
	const changeFor = (entry: DirectoryEntry) => workspaceAccess && syncChanges?.get(entry.id);
	function profile(person: DirectoryEntry) {
		return (
			<PersonProfile
				person={person}
				places={data.places}
				selected={selected}
				choose={choose}
				offer={missing(person)}
				workspaceName={workspaceName}
				workspaceAccess={workspaceAccess}
				change={changeFor(person)}
				access={access}
			/>
		);
	}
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
			</div>
		);
	}
	if (view.person !== undefined) {
		return (
			<PageHeader
				title="Person unavailable"
				back={<PageBackLink onClick={back}>Back to People</PageBackLink>}
			/>
		);
	}
	const matches = data.people;
	const additions = matches.filter((entry) => changeFor(entry) === "add").length;
	const removals = matches.filter((entry) => changeFor(entry) === "remove").length;
	const hasChanges = additions + removals > 0;
	const changesOnly =
		view.changesOnly === true && workspaceAccess !== undefined && syncChanges !== undefined;
	const rows = changesOnly ? matches.filter((entry) => changeFor(entry) !== undefined) : matches;
	const invalid = view.where !== undefined && !selected;
	const path = selected && places.find((place) => place.children.includes(selected));
	const personSearch: Record<string, unknown> = { where: view.where };
	const destination = (entry: DirectoryEntry) => ({
		to: `/w/${encodeURIComponent(workspaceSlug)}/people/${encodeURIComponent(entry.id)}`,
		search: personSearch,
	});
	const byPath = new Map(rows.map((entry, index) => [destination(entry).to, index]));
	function resolve({ pathname, search, hash }: DetailAddress): DetailView | undefined {
		const index = byPath.get(pathname);
		if (invalid || index === undefined || hash !== "" || search.where !== view.where) {
			return;
		}
		const person = rows[index];
		if (!person) {
			return;
		}
		const previous = rows[index - 1];
		const next = rows[index + 1];
		return {
			title: person.name,
			navigation: {
				noun: "person",
				previous: previous && destination(previous),
				next: next && destination(next),
			},
			content: (
				<div data-agent-hidden className="space-y-5">
					<div className="flex items-center gap-3">
						<PersonAvatar person={person} size="lg" />
						<span className="min-w-0 flex-1 truncate text-sm text-muted-foreground">
							{selected?.name ?? workspaceName}
						</span>
						{work(person)}
					</div>
					{profile(person)}
				</div>
			),
		};
	}
	return (
		<DetailBoundary mode="list" workspaceSlug={workspaceSlug} resolve={resolve}>
			<div className="@container/where space-y-4">
				<div className="grid items-start gap-5 @3xl/where:grid-cols-[13rem_minmax(0,1fr)] @5xl/where:gap-9">
					<Where places={data.places} value={view.where} onChange={choose} />
					{invalid ? (
						<div className="space-y-3">
							<p>Place unavailable</p>
							<InlineLink onClick={() => choose()}>Back to People</InlineLink>
						</div>
					) : (
						<div className="@container/people min-w-0 space-y-4">
							{selected && (
								<div className="space-y-3">
									{path && <InlineLink onClick={() => choose(path.key)}>{path.name}</InlineLink>}
									<div className="flex flex-wrap items-center gap-3">
										<PlacePicture place={selected} size="lg" />
										<div className="min-w-0 flex-1">
											<h2 className="text-lg font-semibold wrap-anywhere">{selected.name}</h2>
											<div className="flex flex-wrap items-center gap-1 text-xs text-muted-foreground">
												<selected.tool.mark aria-hidden size={14} />
												{selected.tool.name} {definition?.name.toLowerCase()}
											</div>
										</div>
										{work()}
										{manage?.(selected)}
										{selected.href !== undefined && (
											<InlineLink href={selected.href} external>
												Open in {selected.tool.name}
											</InlineLink>
										)}
									</div>
									{selected.children.length > 0 && (
										<div className="flex flex-wrap items-center gap-x-4 gap-y-2 text-sm @3xl/where:hidden">
											<span className="text-muted-foreground">{definition?.children}</span>
											{selected.children.map((child) => (
												<InlineLink key={child.key} onClick={() => choose(child.key)}>
													{child.name}
												</InlineLink>
											))}
										</div>
									)}
								</div>
							)}
							{selected && membershipRule?.(selected)}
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
										{hasChanges ? syncLabel(additions, removals) : "Next sync changes"}
									</Toggle>
								</div>
							)}
							{rows.length === 0 && (
								<p className="text-sm text-muted-foreground">
									{(view.q?.trim() ?? "") === "" ? "No people to show" : "No matching people"}
								</p>
							)}
							{rows.length > 0 && (
								<PeopleTable
									rows={rows}
									places={data.places}
									selected={selected}
									destination={destination}
									work={work}
									choose={choose}
									more={more}
								/>
							)}
						</div>
					)}
				</div>
			</div>
		</DetailBoundary>
	);
}

function PeopleTable({
	rows,
	places,
	selected,
	destination,
	work,
	choose,
	more,
}: {
	rows: DirectoryEntry[];
	places: PeoplePlace[];
	selected?: PeoplePlace;
	destination: (entry: DirectoryEntry) => { to: string; search: Record<string, unknown> };
	work: (entry: DirectoryEntry) => ReactNode;
	choose: (place: string) => void;
	more?: MorePages;
}) {
	const detailLink = useDetailLink();
	const current = useSelectedDetailPath();
	return (
		<>
			<Table aria-label="People" aria-busy={more?.isLoadingMore} className="table-fixed">
				<TableHeader>
					<TableRow>
						<TableHead scope="col" className="ps-0">
							Person<span className="hidden @md/people:inline"> and accounts</span>
						</TableHead>
						<TableHead scope="col" className="w-24 px-1 @md/people:w-[39%]">
							{selected && selected.children.length > 0
								? (selected.tool.people?.places.get(selected.kind)?.children ?? "Places")
								: "Places"}
						</TableHead>
						<TableHead scope="col" className="w-14 px-0 @md/people:w-20">
							<span className="sr-only">Links</span>
						</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody data-agent-hidden>
					{rows.map((entry) => {
						const target = destination(entry);
						const link = detailLink({ ...target, replace: true });
						const visible = (place: PeoplePlace): PeoplePlace[] =>
							entry.accounts.some((account) => account.places.includes(place.key))
								? [place]
								: place.children.flatMap(visible);
						const roots = (
							selected && selected.children.length > 0 ? selected.children : places
						).flatMap(visible);
						const accounts = entry.accounts.filter(
							(account) => !selected || account.places.includes(selected.key),
						);
						return (
							<TableRow key={entry.id} variant={target.to === current ? "highlighted" : "default"}>
								<TableHead scope="row" variant="body" className="ps-0 pe-1 @sm/people:py-2">
									<div className="flex min-w-0 items-center gap-2">
										<PersonAvatar person={entry} size="lg" className="hidden @sm/people:flex" />
										<InlineLink className="block min-w-0" tone="action" render={<Link {...link} />}>
											<bdi className="block truncate">{entry.name}</bdi>
											<span className="flex items-center gap-2 text-xs font-normal text-muted-foreground">
												{accounts.slice(0, 4).map(({ key, login, tool, host, automated }) => (
													<span key={key} className="inline-flex min-w-0 items-center gap-1">
														<tool.mark aria-hidden size={14} className="shrink-0" />
														<span className="sr-only">{tool.name}</span>
														<span className={login === entry.name ? "sr-only" : "truncate"}>
															{login !== entry.name && login}
															{host !== undefined && <> on {host}</>}
															{automated === true && " (automated)"}
														</span>
													</span>
												))}
												{accounts.length > 4 && <span>+{accounts.length - 4}</span>}
											</span>
										</InlineLink>
									</div>
								</TableHead>
								<TableCell className="px-1">
									<Places places={roots} choose={choose} link={<Link {...link} />} />
								</TableCell>
								<TableCell className="px-0 text-end">{work(entry)}</TableCell>
							</TableRow>
						);
					})}
				</TableBody>
				{more?.isLoadingMore === true && (
					<TableSkeleton
						columns={["w-36", "w-28", null]}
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

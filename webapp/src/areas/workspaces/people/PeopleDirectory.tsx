import { useSearch } from "@tanstack/react-router";
import { cn } from "cn";
import { ChevronRightIcon } from "lucide-react";
import type { ReactNode } from "react";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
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
import type { LibraryAdapter } from "@/integrations/define-integration";
import { personLevel, placeLevel } from "@/integrations/levels/level-kinds";
import { useWorkTrail } from "@/integrations/levels/work-trail";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { WorkLevelStack } from "@/integrations/levels/WorkLevelStack";
import { allPlaces, type PeoplePlace } from "@/integrations/places/people";
import { Where, PlacePicture } from "@/integrations/places/Where";
import type { LoadState } from "@/lib/panel-state";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";
import { peopleKinds, peopleStack, workAddress } from "./people-address";
import { PersonDrawer } from "./PersonDrawer";
import { PersonPage, membershipDetails } from "./PersonPage";
import { PlaceDrawer } from "./PlaceDrawer";

export interface DirectoryEntry {
	id: string;
	name: string;
	avatarUrl?: string;
	accountId?: string;
	isYou?: boolean;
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
}
export interface DirectoryView {
	place?: string;
	person?: string;
	q?: string;
}
interface Props {
	retryRef?: React.Ref<HTMLButtonElement>;
	personStates?: ReadonlyMap<string, LoadState>;
	placeRoster: (placeKey: string, work: (entry: DirectoryEntry) => ReactNode) => ReactNode;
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
					<InlineLink
						key={place.key}
						tone="action"
						render={<WorkLevelLink level={placeLevel(place.key)} />}

						className={cn(
							"min-w-0 items-center only:col-span-full",
							[
								"inline-flex",
								"hidden @min-[18rem]/places:inline-flex",
								"hidden @min-[29rem]/places:inline-flex",
								"hidden @min-[39rem]/places:inline-flex",
							][index],
						)}
					>
						<span className="hidden size-6 shrink-0 items-center justify-center @min-[8rem]/places:inline-flex">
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

export function PeopleWorkLink({
	workspaceSlug,
	person: entry,
	place,
}: {
	workspaceSlug: string;
	person?: DirectoryEntry;
	place?: string;
}) {
	return (
		<InlineLink
			tone="action"
			href={workAddress(workspaceSlug, { place, person: entry?.id })}
			aria-label={entry ? `Work by ${entry.name}` : undefined}
		>
			Work
			<ChevronRightIcon size={14} aria-hidden />
		</InlineLink>
	);
}
type PeopleEntry = ReturnType<typeof peopleStack>[number];

/** Search for a person by name or account. Filter by membership and open a row to see the person's roles. */
export function PeopleDirectory({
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
	const choose = (place?: string) => onChange({ place });
	const work = (entry?: DirectoryEntry, place?: string) => (
		<PeopleWorkLink workspaceSlug={workspaceSlug} person={entry} place={place ?? view.place} />
	);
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
				const place = entry.kind === "place" ? placeByKey.get(entry.id) : undefined;
				return {
					label: labelOf(entry),
					personal: entry.kind === "person",
					mark: person ? (
						<PersonAvatar person={person} size="sm" />
					) : (
						place && <PlacePicture place={place} />
					),
				};
			})}
			onBackTo={backTo}
			levels={{
				place: (entry, at) => {
					const place = placeByKey.get(entry.id);
					return (
						<PlaceDrawer
							{...at}
							place={place}
							onSelect={choose}
							workspaceSlug={workspaceSlug}
							places={places}
							roster={place && placeRoster(place.key, (person) => work(person, place.key))}
						/>
					);
				},
				person: (entry, at) => {
					const person = peopleById.get(entry.id);
					const parent = at.context.place;
					const context = parent === undefined ? undefined : placeByKey.get(parent);
					const index = at.nested || subject ? -1 : rows.findIndex((row) => row.id === entry.id);
					return (
						<PersonDrawer
							{...at}
							person={person}
							state={personStates?.get(entry.id)}
							places={data.places}
							selected={context ?? selected}
							previous={rows[index - 1]}
							next={index >= 0 ? rows[index + 1] : undefined}
							workspaceSlug={workspaceSlug}
							query={view.q}
							work={person && work(person, context?.key)}
						/>
					);
				},
			}}
		/>
	);
	if (view.person !== undefined) {
		return (
			<>
				<PersonPage
					person={subject}
					places={data.places}
					selected={selected}
					state={personStates?.get(view.person)}
					onBack={back}
					actions={subject && work(subject)}
				/>
				{subject && levels}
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
										<InlineLink render={<WorkLevelLink level={placeLevel(path.key)} />}>
											{path.name}
										</InlineLink>
									)}
									<div className="flex flex-wrap items-center gap-3">
										<PlacePicture place={selected} size="lg" />
										<div className="min-w-0 grow basis-32">
											<h2 className="text-lg font-semibold wrap-anywhere">
												<InlineLink
													tone="inherit"
													render={<WorkLevelLink level={placeLevel(selected.key)} />}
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
													render={<WorkLevelLink level={placeLevel(child.key)} />}
												>
													{child.name}
												</InlineLink>
											))}
										</div>
									)}
								</div>
							)}

							<SearchInput
								aria-label="Search people"
								placeholder="Search names and accounts"
								className="max-w-sm"
								value={view.q ?? ""}
								maxLength={200}
								onValueChange={(q) => onChange({ ...view, person: undefined, q: q || undefined })}
							/>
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
						<TableHead
							scope="col"
							className={cn("ps-0", membership && hasPlaces && "@2xl/people:w-[29%]")}
						>
							Person<span className="hidden @md/people:inline"> and accounts</span>
						</TableHead>
						{columns.map((column, index) => (
							<TableHead
								key={column.title}
								scope="col"
								className={cn(
									"hidden px-1 @2xl/people:table-cell",
									index === 0 && "@2xl/people:w-[7.5rem]",
								)}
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
									columns.length === 1 && hasPlaces && "@2xl/people:w-auto",
									columns.length > 1 && hasPlaces && "@2xl/people:w-[25%]",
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
											render={<WorkLevelLink level={personLevel(entry.id)} />}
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
												{membershipDetails(selected, member)}
											</div>
										)}
										{hasPlaces && (
											<div className="@container/places">
												<Places places={ordered} entry={entry} />
											</div>
										)}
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

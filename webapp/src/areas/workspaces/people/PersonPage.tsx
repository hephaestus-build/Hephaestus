import type { ReactNode } from "react";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Table,
	TableHeader,
	TableBody,
	TableHead,
	TableRow,
	TableCell,
} from "@/components/ui/table";
import { placeLevel } from "@/integrations/levels/level-kinds";
import { LevelNotAvailable, LevelError, LevelLoading } from "@/integrations/levels/LevelStates";
import { PersonPageHeader } from "@/integrations/levels/PersonPageHeader";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { allPlaces, type PeoplePlace, type PlaceMembership } from "@/integrations/places/people";
import { PlacePicture } from "@/integrations/places/Where";
import type { LoadState } from "@/lib/panel-state";
import type { DirectoryEntry } from "./PeopleDirectory";

export function membershipDetails(place: PeoplePlace, member: PlaceMembership) {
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

function MembershipName({ root }: { root: PeoplePlace }) {
	const view = root.tool.people?.places.get(root.kind);
	return (
		<div className="flex min-w-0 items-start gap-3">
			<PlacePicture place={root} size="default" />
			<div className="min-w-0">
				<h2 className="flex items-baseline gap-1">
					<InlineLink
						tone="action"
						render={<WorkLevelLink level={placeLevel(root.key)} />}
						className="min-w-0 wrap-anywhere"
					>
						{root.name}
					</InlineLink>
					{root.href !== undefined && (
						<InlineLink external href={root.href} tone="muted" className="shrink-0">
							<span className="sr-only">
								Open {root.name} in {root.tool.name}
							</span>
						</InlineLink>
					)}
				</h2>
				<span className="block text-xs font-normal wrap-anywhere text-muted-foreground">
					{root.tool.name} {view?.name.toLowerCase()}
				</span>
			</div>
		</div>
	);
}

function personGroups(places: PeoplePlace[], person: string, selected?: PeoplePlace) {
	const groups = places.flatMap((root) => {
		const member = root.members.find((row) => row.person === person);
		const children = allPlaces(root.children);
		const memberships = children.flatMap((place) => {
			const child = place.members.find((row) => row.person === person);
			return child ? [{ place, member: child }] : [];
		});
		if (!member && memberships.length === 0) {
			return [];
		}
		const view = root.tool.people?.places.get(root.kind);
		const facts = new Map<string, string>();
		if (member) {
			for (const column of view?.columns ?? []) {
				const value = column.text(member, root);
				if (value !== undefined) {
					facts.set(column.title, value);
				}
			}
		}
		const current = selected !== undefined && (root === selected || children.includes(selected));
		if (current) {
			memberships.sort((a, b) => Number(b.place === selected) - Number(a.place === selected));
		}
		return [{ root, facts, memberships, kind: view?.name, noun: view?.children, current }];
	});
	return groups.sort((a, b) => Number(b.current) - Number(a.current));
}

function commonLabel([first, ...rest]: (string | undefined)[]) {
	return rest.every((label) => label === first) ? first : undefined;
}

function ChildMemberships({
	memberships,
	noun,
	showNoun,
}: {
	memberships: { place: PeoplePlace; member: PlaceMembership }[];
	noun?: string;
	showNoun: boolean;
}) {
	const first = memberships[0];
	if (!first) {
		return null;
	}
	const role = first.member.roleName;
	const shared =
		memberships.length > 1 &&
		role !== undefined &&
		noun !== undefined &&
		memberships.every(({ member }) => member.roleName === role);
	const commonSource =
		first.member.origin !== undefined &&
		memberships.length > 1 &&
		memberships.every(
			({ member }) => member.origin === first.member.origin && member.from === first.member.from,
		);
	return (
		<div className="space-y-1">
			<div className="flex flex-wrap gap-x-3 text-xs text-muted-foreground">
				{shared ? (
					<span>
						{role} in {memberships.length} {noun.toLowerCase()}
					</span>
				) : (
					showNoun && noun
				)}
				{commonSource &&
					membershipDetails(first.place, {
						person: first.member.person,
						origin: first.member.origin,
						from: first.member.from,
					})}
			</div>
			<ul className="flex flex-wrap gap-x-4 gap-y-1">
				{memberships.map(({ place, member }) => (
					<li key={place.key} className="flex min-w-0 flex-wrap items-baseline gap-x-2">
						<InlineLink tone="action" render={<WorkLevelLink level={placeLevel(place.key)} />}>
							{place.name}
						</InlineLink>
						{membershipDetails(place, {
							...member,
							roleName: shared ? undefined : member.roleName,
							origin: commonSource ? undefined : member.origin,
						})}
					</li>
				))}
			</ul>
		</div>
	);
}

export function personIdentity(person: DirectoryEntry) {
	return {
		name: person.name,
		avatarUrl: person.avatarUrl,
		isYou: person.isYou,
		unlinked: person.accountId === undefined && person.accounts.length > 0,
		accounts: person.accounts.map(({ tool, login, host, href }) => ({
			provider: tool.provider,
			name: login,
			host,
			href,
		})),
	};
}

export function PersonState({ state }: { state?: LoadState }) {
	if (state?.status === "loading") {
		return <LevelLoading label="Loading person…" />;
	}
	if (state?.status === "error") {
		return <LevelError what="this person" {...state} />;
	}
	return <LevelNotAvailable what="person" />;
}

/** A person's memberships, with the selected organization or group first. */
export function PersonProfile({
	person,
	places,
	selected,
}: {
	person: DirectoryEntry;
	places: PeoplePlace[];
	selected?: PeoplePlace;
}) {
	const groups = personGroups(places, person.id, selected);
	if (groups.length === 0) {
		return person.accounts.length === 0 ? (
			<p className="text-sm text-muted-foreground">No connected accounts</p>
		) : null;
	}
	const tools = new Set(groups.map((group) => group.root.tool));
	return (
		<div className="space-y-5">
			{[...tools].map((tool) => (
				<ToolMemberships
					key={tool.provider}
					name={tool.name}
					groups={groups.filter((group) => group.root.tool === tool)}
				/>
			))}
		</div>
	);
}

function ToolMemberships({
	name,
	groups,
}: {
	name: string;
	groups: ReturnType<typeof personGroups>;
}) {
	const columns = [...new Set(groups.flatMap((group) => [...group.facts.keys()]))];
	const hasChildren = groups.some((group) => group.memberships.length > 0);
	const kind = commonLabel(groups.map((group) => group.kind));
	const noun = commonLabel(groups.map((group) => group.noun));
	return (
		<Table aria-label={`${name} memberships`} stacked className="table-fixed" data-agent-hidden>
			<TableHeader>
				<TableRow>
					<TableHead scope="col" className="w-[30%] ps-0">
						{kind ?? "Name"}
					</TableHead>
					{columns.map((column) => (
						<TableHead scope="col" key={column} className="w-[15%] px-1">
							{column}
						</TableHead>
					))}
					{hasChildren && (
						<TableHead scope="col" className="pe-0">
							{noun ?? "Memberships"}
						</TableHead>
					)}
				</TableRow>
			</TableHeader>
			<TableBody>
				{groups.map((group) => (
					<TableRow key={group.root.key}>
						<TableHead scope="row" variant="body" className="ps-0">
							<MembershipName root={group.root} />
						</TableHead>
						{columns.map((column) => (
							<TableCell
								label={column}
								key={column}
								className="px-1 align-top wrap-anywhere whitespace-normal @max-2xl/table:empty:hidden"
							>
								{group.facts.get(column)}
							</TableCell>
						))}
						{hasChildren && (
							<TableCell
								label={noun}
								className="pe-0 align-top wrap-anywhere whitespace-normal @max-2xl/table:empty:hidden"
							>
								<ChildMemberships
									memberships={group.memberships}
									noun={group.noun}
									showNoun={noun === undefined}
								/>
							</TableCell>
						)}
					</TableRow>
				))}
			</TableBody>
		</Table>
	);
}

/** Shows one person's connected accounts and roles. Open a membership to see who else belongs to it. */
export function PersonPage({
	person,
	places,
	selected,
	state,
	onBack,
	access,
}: {
	person?: DirectoryEntry;
	places: PeoplePlace[];
	selected?: PeoplePlace;
	state?: LoadState;
	onBack: () => void;
	access?: ReactNode;
}) {
	const back = <PageBackLink onClick={onBack}>Back to People</PageBackLink>;
	if (!person) {
		return (
			<>
				{state?.status === "loading" ? (
					<PersonPageHeader loading name="" accounts={[]} back={back} />
				) : (
					<PageHeader title="Person" back={back} />
				)}
				<PersonState state={state} />
			</>
		);
	}
	return (
		<div data-agent-hidden className="mx-auto w-full max-w-5xl space-y-5">
			<PersonPageHeader back={back} {...personIdentity(person)} />
			{access}
			<PersonProfile person={person} places={places} selected={selected} />
		</div>
	);
}

import type { ReactElement } from "react";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { InlineLink } from "@/components/ui/inline-link";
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
					<InlineLink tone="action" render={<WorkLevelLink level={placeLevel(root.key)} />}>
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
				{membership && membershipDetails(root, membership)}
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
						membershipDetails(children[0].place, {
							person,
							origin: first.origin,
							from: first.from,
						})}
					<ul className="flex flex-wrap gap-x-4 gap-y-1">
						{children.map(({ place, member }) => (
							<li className="flex flex-wrap items-baseline gap-x-2 gap-y-1" key={place.key}>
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
			)}
		</section>
	);
}

export function personIdentity(person: DirectoryEntry) {
	return {
		name: person.name,
		avatarUrl: person.avatarUrl,
		isYou: person.isYou,
		unlinked: person.accountId === undefined && person.accounts.length > 0,
		accounts: person.accounts.map(({ tool, login, host, href, automated }) => ({
			provider: tool.provider,
			name: automated === true ? `${login} (automated)` : login,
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

/** A person's accounts and memberships, with the selected organization or group first. */
export function PersonProfile({
	person,
	places,
	selected,
}: {
	person: DirectoryEntry;
	places: PeoplePlace[];
	selected?: PeoplePlace;
}) {
	const groups = personGroups(places, person, selected);
	const single = groups.length === 1;
	return (
		<div className="space-y-5" data-agent-hidden>
			{person.accounts.length === 0 && groups.length === 0 && (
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
		</div>
	);
}

/** Shows one person's connected accounts and roles. Open a membership to see who else belongs to it. */
export function PersonPage({
	person,
	places,
	selected,
	state,
	onBack,
	actions,
}: {
	person?: DirectoryEntry;
	places: PeoplePlace[];
	selected?: PeoplePlace;
	state?: LoadState;
	onBack: () => void;
	actions?: ReactElement;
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
	const single = personGroups(places, person, selected).length === 1;
	return (
		<div
			data-agent-hidden
			className={
				single ? "mx-auto w-full max-w-xl space-y-8" : "mx-auto w-full max-w-3xl space-y-5"
			}
		>
			<PersonPageHeader back={back} {...personIdentity(person)} actions={actions} />
			<PersonProfile person={person} places={places} selected={selected} />
		</div>
	);
}

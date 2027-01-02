import type { ReactNode } from "react";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import {
	LevelNotAvailable,
	LevelError,
	LevelLoading,
} from "@/components/patterns/status/LevelStates";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Table,
	TableHeader,
	TableBody,
	TableHead,
	TableRow,
	TableCell,
} from "@/components/ui/table";
import { structureView } from "@/domain/integrations/structure-tree";
import { structureLevel } from "@/domain/items/levels/level-kinds";
import { WorkLevelLink } from "@/domain/items/levels/WorkLevelLink";
import { allStructures, type Structure, type StructureMembership } from "@/domain/people/structure";
import { StructurePicture } from "@/domain/people/StructurePicture";
import type { LoadState } from "@/lib/panel-state";
import { membershipDetails } from "@/modules/context/entities/people/membership-details";
import { PersonPageHeader } from "@/modules/context/queries/PersonPageHeader";
import type { DirectoryEntry } from "./directory";

function MembershipName({ root }: { root: Structure }) {
	const view = structureView(root);
	return (
		<div className="flex min-w-0 items-start gap-3">
			<StructurePicture structure={root} size="default" />
			<div className="min-w-0">
				<h2 className="flex items-baseline gap-1">
					<InlineLink
						tone="action"
						render={<WorkLevelLink level={structureLevel(root.key)} />}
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

function personGroups(structures: Structure[], person: string, selected?: Structure) {
	const groups = structures.flatMap((root) => {
		const member = root.members.find((row) => row.person === person);
		const children = allStructures(root.children);
		const memberships = children.flatMap((structure) => {
			const child = structure.members.find((row) => row.person === person);
			return child ? [{ structure, member: child }] : [];
		});
		if (!member && memberships.length === 0) {
			return [];
		}
		const view = structureView(root);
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
			memberships.sort(
				(a, b) => Number(b.structure === selected) - Number(a.structure === selected),
			);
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
	memberships: { structure: Structure; member: StructureMembership }[];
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
					membershipDetails(first.structure, {
						person: first.member.person,
						origin: first.member.origin,
						from: first.member.from,
					})}
			</div>
			<ul className="flex flex-wrap gap-x-4 gap-y-1">
				{memberships.map(({ structure, member }) => (
					<li key={structure.key} className="flex min-w-0 flex-wrap items-baseline gap-x-2">
						<InlineLink
							tone="action"
							render={<WorkLevelLink level={structureLevel(structure.key)} />}
						>
							{structure.name}
						</InlineLink>
						{membershipDetails(structure, {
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
		// The heading above it already says that the person loads.
		return <LevelLoading label="Loading accounts and memberships…" />;
	}
	if (state?.status === "error") {
		return <LevelError what="this person" {...state} />;
	}
	return <LevelNotAvailable what="person" />;
}

/** A person's memberships, with the selected organization or group first. */
export function PersonProfile({
	person,
	structures,
	selected,
}: {
	person: DirectoryEntry;
	structures: Structure[];
	selected?: Structure;
}) {
	const groups = personGroups(structures, person.id, selected);
	if (groups.length === 0) {
		return person.accounts.length === 0 ? (
			<p className="text-sm text-muted-foreground">No linked accounts</p>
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

/** Shows one person's linked accounts and roles. Open a membership to see who else belongs to it. */
export function PersonPage({
	person,
	structures,
	selected,
	state,
	onBack,
	access,
}: {
	person?: DirectoryEntry;
	structures: Structure[];
	selected?: Structure;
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
			<PersonProfile person={person} structures={structures} selected={selected} />
		</div>
	);
}

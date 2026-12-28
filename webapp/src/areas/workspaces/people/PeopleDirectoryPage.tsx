import { Link } from "@tanstack/react-router";
import { UsersRoundIcon } from "lucide-react";
import type { ReactNode } from "react";

import type { TeamInfo, WorkspacePerson } from "@/api/types.gen";
import { PeopleLink } from "@/components/patterns/details/PeopleLink";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { SearchInput } from "@/components/ui/input-group";
import { Item, ItemContent, ItemDescription, ItemGroup } from "@/components/ui/item";
import { Pagination, type PaginationLinks } from "@/components/ui/pagination";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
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
import type { LoadState } from "@/lib/panel-state";

interface PeopleDirectoryPageProps {
	workspaceSlug: string;
	people: readonly WorkspacePerson[];
	teams: readonly TeamInfo[];
	state: LoadState;
	teamsState: LoadState;
	search: string;
	team?: string;
	grouped: boolean;
	page: number;
	pageCount: number;
	pageLinks: PaginationLinks;
	onSearch: (q: string) => void;
	onTeam: (team: string | undefined) => void;
	onGroup: (grouped: boolean) => void;
	onReset: () => void;
}

export function PeopleDirectoryPage({
	workspaceSlug,
	people,
	teams,
	state,
	teamsState,
	search,
	team,
	grouped,
	page,
	pageCount,
	pageLinks,
	onSearch,
	onTeam,
	onGroup,
	onReset,
}: PeopleDirectoryPageProps) {
	const personRow = (person: WorkspacePerson) => (
		<TableRow key={person.id}>
			<TableCell>
				<PeopleLink
					subject={{ kind: "person", name: person.name, avatarUrl: person.avatarUrl }}
					render={
						<Link
							to="/w/$workspaceSlug/people/$personId"
							params={{ workspaceSlug, personId: person.id }}
						/>
					}
				/>
				{person.formerMember && <p className="text-xs text-muted-foreground">Former member</p>}
			</TableCell>
			<TableCell>
				<ul className="flex flex-wrap gap-x-4 gap-y-1">
					{person.teams.map(({ id, name }) => (
						<li key={id} className="min-w-0">
							<PeopleLink
								subject={{ kind: "team", name }}
								render={
									<Link
										to="/w/$workspaceSlug/teams/$teamId"
										params={{ workspaceSlug, teamId: String(id) }}
									/>
								}
							/>
						</li>
					))}
				</ul>
			</TableCell>
		</TableRow>
	);

	const groups = teams
		.filter(({ id }) => team === undefined || String(id) === team)
		.map((group) => ({
			group,
			members: people.filter((person) => person.teams.some(({ id }) => id === group.id)),
		}));
	const ungrouped = people.filter((person) => person.teams.length === 0);
	let body: ReactNode;
	if (grouped && teamsState.status === "ready") {
		body = (
			<div className="space-y-5">
				{groups.map(({ group, members }) => (
					<Section
						key={group.id}
						title={
							<PeopleLink
								subject={{ kind: "team", name: group.name }}
								render={
									<Link
										to="/w/$workspaceSlug/teams/$teamId"
										params={{ workspaceSlug, teamId: String(group.id) }}
									/>
								}
							/>
						}
					>
						{members.length > 0 ? (
							<PeopleTable>{members.map(personRow)}</PeopleTable>
						) : (
							<p className="text-sm text-muted-foreground">No people on this page.</p>
						)}
					</Section>
				))}
				{ungrouped.length > 0 && (
					<Section title="No team">
						<PeopleTable>{ungrouped.map(personRow)}</PeopleTable>
					</Section>
				)}
			</div>
		);
	} else {
		body = <PeopleTable>{people.map(personRow)}</PeopleTable>;
	}

	const hasFilter = search.length > 0 || team !== undefined;
	return (
		<PageLayout>
			<PageHeader title="People" />
			<FilterToolbar hasFilter={hasFilter} onReset={onReset}>
				<SearchInput
					aria-label="Search people"
					placeholder="Search people…"
					value={search}
					onChange={(event) => onSearch(event.target.value)}
				/>
				{teams.length > 0 && (
					<>
						<Select
							value={team ?? "all"}
							items={[
								{ value: "all", label: "All teams" },
								...teams.map(({ id, name }) => ({ value: String(id), label: name })),
							]}
							onValueChange={(value) => onTeam(value === "all" ? undefined : (value ?? undefined))}
						>
							<SelectTrigger aria-label="Team">
								<SelectValue />
							</SelectTrigger>
							<SelectContent aria-label="Teams" />
						</Select>
						<Toggle
							variant="outline"
							pressed={grouped}
							onPressedChange={(pressed) => onGroup(pressed)}
						>
							Group by team
						</Toggle>
					</>
				)}
			</FilterToolbar>
			{state.status === "loading" && <PeopleTable loading />}
			{state.status === "error" && <QueryErrorAlert title="We could not load people" {...state} />}
			{state.status === "ready" &&
				(people.length === 0 && (!grouped || groups.length === 0) ? (
					<EmptyState
						icon={<UsersRoundIcon />}
						title={hasFilter ? "No people match" : "No people yet"}
						action={
							hasFilter ? (
								<Button variant="outline" onClick={onReset}>
									Clear filters
								</Button>
							) : undefined
						}
					/>
				) : (
					body
				))}
			{state.status === "ready" && (
				<Pagination
					aria-label="People pages"
					page={page + 1}
					pageCount={pageCount}
					{...pageLinks}
				/>
			)}
			{teamsState.status === "error" && (
				<QueryErrorAlert title="We could not load teams" {...teamsState} />
			)}
			{!grouped && teams.length > 0 && <PeopleTeams workspaceSlug={workspaceSlug} teams={teams} />}
		</PageLayout>
	);
}

export function PeopleTeams({
	workspaceSlug,
	teams,
}: {
	workspaceSlug: string;
	teams: readonly TeamInfo[];
}) {
	return (
		<Section title="Teams" id="teams">
			<ItemGroup render={<ul />} variant="outline">
				{teams.map((team) => (
					<Item render={<li />} key={team.id} variant="row">
						<ItemContent>
							<PeopleLink
								subject={{ kind: "team", name: team.name }}
								render={
									<Link
										to="/w/$workspaceSlug/teams/$teamId"
										params={{ workspaceSlug, teamId: String(team.id) }}
									/>
								}
							/>
							{team.description !== undefined && (
								<ItemDescription>{team.description}</ItemDescription>
							)}
						</ItemContent>
					</Item>
				))}
			</ItemGroup>
		</Section>
	);
}

function PeopleTable({ loading, children }: { loading?: boolean; children?: ReactNode }) {
	return (
		<Table aria-label="People" aria-busy={loading}>
			<TableHeader>
				<TableRow variant="static">
					<TableHead>Name</TableHead>
					<TableHead>Teams</TableHead>
				</TableRow>
			</TableHeader>
			{loading === true ? (
				<TableSkeleton columns={["w-32", "w-20"]} />
			) : (
				<TableBody>{children}</TableBody>
			)}
		</Table>
	);
}

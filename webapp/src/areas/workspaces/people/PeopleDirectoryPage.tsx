import { Link } from "@tanstack/react-router";
import { UsersRoundIcon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import type { TeamInfo, WorkspacePerson } from "@/api/types.gen";
import { PeopleLink } from "@/components/patterns/details/PeopleLink";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { SearchInput } from "@/components/ui/input-group";
import { Pagination, type PaginationLinks } from "@/components/ui/pagination";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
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
import type { LoadState } from "@/lib/panel-state";

import { PeopleTeams } from "./PeopleTeams";

interface PeopleDirectoryPageProps {
	workspaceSlug: string;
	people: readonly WorkspacePerson[];
	teams: readonly TeamInfo[];
	state: LoadState;
	teamsState: LoadState;
	search: string;
	team?: string;
	teamSearch: string;
	teamProjects?: ReactElement;
	showAll?: boolean;
	page: number;
	pageCount: number;
	pageLinks: PaginationLinks;
	onSearch: (q: string) => void;
	onTeam: (team: string | undefined) => void;
	onTeamSearch: (q: string) => void;
	onShowAll?: (showAll: boolean) => void;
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
	teamSearch,
	teamProjects,
	showAll,
	page,
	pageCount,
	pageLinks,
	onSearch,
	onTeam,
	onTeamSearch,
	onShowAll,
	onReset,
}: PeopleDirectoryPageProps) {
	const showTeams = teams.length > 0 || people.some((person) => person.teams.length > 0);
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
			{showTeams && (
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
			)}
		</TableRow>
	);

	const hasFilter = search.length > 0 || team !== undefined;
	const browsingTeams =
		!hasFilter && showAll !== true && (teams.length > 0 || teamsState.status === "loading");
	return (
		<PageLayout>
			<PageHeader title="People" />
			{!hasFilter && showAll !== true && teamProjects}
			{teams.length > 0 && (
				<SegmentedControl
					aria-label="People view"
					value={browsingTeams ? "teams" : "people"}
					onValueChange={(view) => onShowAll?.(view === "people")}
				>
					<SegmentedControlItem value="teams">Teams</SegmentedControlItem>
					<SegmentedControlItem value="people">All people</SegmentedControlItem>
				</SegmentedControl>
			)}
			{!browsingTeams && (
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
									{ value: "none", label: "No team" },
									...teams.map(({ id, name }) => ({ value: String(id), label: name })),
								]}
								onValueChange={(value) =>
									onTeam(value === "all" ? undefined : (value ?? undefined))
								}
							>
								<SelectTrigger aria-label="Team">
									<SelectValue />
								</SelectTrigger>
								<SelectContent aria-label="Teams" />
							</Select>
							<Button variant="outline" onClick={() => onShowAll?.(false)}>
								Group by team
							</Button>
						</>
					)}
				</FilterToolbar>
			)}
			{state.status === "loading" && !browsingTeams && (
				<PeopleTable showTeams={showTeams} loading />
			)}
			{!browsingTeams && state.status === "error" && (
				<QueryErrorAlert title="We could not load people" {...state} />
			)}
			{state.status === "ready" &&
				!browsingTeams &&
				(people.length === 0 ? (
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
					<PeopleTable showTeams={showTeams}>{people.map(personRow)}</PeopleTable>
				))}
			{state.status === "ready" && !browsingTeams && (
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
			{browsingTeams && (
				<PeopleTeams
					workspaceSlug={workspaceSlug}
					teams={teams}
					search={teamSearch}
					onSearch={onTeamSearch}
				/>
			)}
		</PageLayout>
	);
}

function PeopleTable({
	loading,
	children,
	showTeams,
}: {
	loading?: boolean;
	children?: ReactNode;
	showTeams: boolean;
}) {
	return (
		<Table aria-label="People" aria-busy={loading}>
			<TableHeader>
				<TableRow variant="static">
					<TableHead>Name</TableHead>
					{showTeams && <TableHead>Teams</TableHead>}
				</TableRow>
			</TableHeader>
			{loading === true ? (
				<TableSkeleton columns={showTeams ? ["w-32", "w-20"] : ["w-32"]} />
			) : (
				<TableBody>{children}</TableBody>
			)}
		</Table>
	);
}

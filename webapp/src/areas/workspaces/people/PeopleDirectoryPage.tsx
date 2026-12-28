import { Link } from "@tanstack/react-router";
import { UsersRoundIcon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import type { TeamInfo, WorkspacePerson } from "@/api/types.gen";
import { PeopleLink } from "@/components/patterns/details/PeopleLink";
import { ManageButton } from "@/components/patterns/page/ManagePage";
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

import { MemberWork } from "./MemberWork";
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
	manage?: ReactElement;
	readerId?: string;
	exceptions?: ReactNode;
	teamWork?: ReactNode;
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
	manage,
	readerId,
	exceptions,
	teamWork,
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
	const showWork = people.some((person) => person.work != null);
	const personRow = (person: WorkspacePerson) => (
		<TableRow key={person.id} className="max-sm:grid max-sm:grid-cols-1">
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
				{person.id === readerId && <span className="ml-2 text-xs text-muted-foreground">You</span>}
				{person.login != null && (
					<p className="mt-1 text-xs text-muted-foreground">@{person.login}</p>
				)}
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
			{showWork && (
				<TableCell className="min-w-0 sm:min-w-52">
					<MemberWork work={person.work} />
				</TableCell>
			)}
		</TableRow>
	);

	const hasFilter = search.length > 0 || team !== undefined;
	const browsingTeams =
		!hasFilter && showAll !== true && (teams.length > 0 || teamsState.status === "loading");
	return (
		<PageLayout>
			<PageHeader title="People" actions={manage && <ManageButton render={manage} />} />
			{exceptions}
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
						<Select
							value={team ?? "all"}
							items={[
								{ value: "all", label: "All teams" },
								{ value: "none", label: "No team" },
								...teams.map(({ id, name }) => ({ value: String(id), label: name })),
							]}
							onValueChange={(value) => onTeam(value === "all" ? undefined : (value ?? undefined))}
						>
							<SelectTrigger aria-label="Team">
								<SelectValue />
							</SelectTrigger>
							<SelectContent aria-label="Teams" />
						</Select>
					)}
				</FilterToolbar>
			)}
			{state.status === "loading" && !browsingTeams && (
				<PeopleTable showTeams={showTeams} loading />
			)}
			{!browsingTeams && state.status === "error" && (
				<QueryErrorAlert title="Couldn’t load people" {...state} />
			)}
			{state.status === "ready" &&
				!browsingTeams &&
				(people.length === 0 ? (
					<EmptyState
						icon={<UsersRoundIcon />}
						title={hasFilter ? "No people match these filters" : "No people yet"}
						action={
							hasFilter ? (
								<Button variant="outline" onClick={onReset}>
									Clear filters
								</Button>
							) : undefined
						}
					/>
				) : (
					<PeopleTable showTeams={showTeams} showWork={showWork}>
						{people.map(personRow)}
					</PeopleTable>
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
				<QueryErrorAlert title="Couldn’t load teams" {...teamsState} />
			)}
			{browsingTeams &&
				(teamWork ?? (
					<PeopleTeams
						workspaceSlug={workspaceSlug}
						teams={teams}
						search={teamSearch}
						onSearch={onTeamSearch}
					/>
				))}
		</PageLayout>
	);
}

function PeopleTable({
	loading,
	children,
	showTeams,
	showWork,
}: {
	loading?: boolean;
	children?: ReactNode;
	showTeams: boolean;
	showWork?: boolean;
}) {
	return (
		<Table className="max-sm:block" aria-label="People" aria-busy={loading}>
			<TableHeader className="max-sm:sr-only">
				<TableRow variant="static">
					<TableHead>Name</TableHead>
					{showTeams && <TableHead>Teams</TableHead>}
					{showWork === true && <TableHead>Current work</TableHead>}
				</TableRow>
			</TableHeader>
			{loading === true ? (
				<TableSkeleton columns={showTeams ? ["w-32", "w-20"] : ["w-32"]} />
			) : (
				<TableBody className="max-sm:block">{children}</TableBody>
			)}
		</Table>
	);
}

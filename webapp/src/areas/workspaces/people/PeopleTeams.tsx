import { Link } from "@tanstack/react-router";

import type { TeamInfo } from "@/api/types.gen";
import { visibleTeamTree } from "@/areas/workspaces/teams/visible-team-tree";
import { ContributorGrid } from "@/components/patterns/content/ContributorGrid";
import { PeopleLink } from "@/components/patterns/details/PeopleLink";
import { Section } from "@/components/patterns/page/Section";
import { Badge } from "@/components/ui/badge";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { SearchInput } from "@/components/ui/input-group";
import { formatNumber } from "@/lib/numbers";
import { hasText } from "@/lib/text";

interface PeopleTeamsProps {
	workspaceSlug: string;
	teams: readonly TeamInfo[];
	search: string;
	onSearch: (q: string) => void;
	manage?: boolean;
}

export function PeopleTeams({ workspaceSlug, teams, search, onSearch, manage }: PeopleTeamsProps) {
	const words = search.trim().toLowerCase();
	const { roots, childrenOf } = visibleTeamTree([...teams]);
	const topLevel = [...roots, ...teams.filter(({ hidden }) => hidden)];
	const matching = (team: TeamInfo): boolean =>
		team.name.toLowerCase().includes(words) || (childrenOf.get(team.id) ?? []).some(matching);
	const membersBelow = new Map<number, Set<number>>();
	function descendants(team: TeamInfo): Set<number> {
		const cached = membersBelow.get(team.id);
		if (cached !== undefined) {
			return cached;
		}
		const ids = new Set(
			(childrenOf.get(team.id) ?? []).flatMap((child) => [
				...child.members.map(({ id }) => id),
				...descendants(child),
			]),
		);
		membersBelow.set(team.id, ids);
		return ids;
	}

	function renderTeam(team: TeamInfo, nested = false) {
		const children = (childrenOf.get(team.id) ?? []).filter(matching);
		const name = (
			<PeopleLink
				subject={{ kind: "team", name: team.name }}
				render={
					<Link
						to="/w/$workspaceSlug/teams/$teamId"
						params={{ workspaceSlug, teamId: String(team.id) }}
					/>
				}
			/>
		);
		const members = (
			<ContributorGrid
				layout="compact"
				contributors={team.members.filter(({ id }) => !descendants(team).has(id))}
				renderLink={(person, props) => (
					<Link
						{...props}
						to="/w/$workspaceSlug/people/$personId"
						params={{ workspaceSlug, personId: `scm-${person.id}` }}
					/>
				)}
				emptyState={
					children.length === 0 ? (
						<p className="text-sm text-muted-foreground">No team members</p>
					) : undefined
				}
			/>
		);
		const context = (
			<div className="space-y-2 text-sm text-muted-foreground">
				<p>
					{formatNumber(team.membershipCount)} {team.membershipCount === 1 ? "member" : "members"} ·{" "}
					{formatNumber(team.repoPermissionCount)}{" "}
					{team.repoPermissionCount === 1 ? "repository" : "repositories"}
				</p>
				{team.labels.length > 0 && (
					<p>Review labels: {[...new Set(team.labels.map((label) => label.name))].join(", ")}</p>
				)}
				{manage === true && team.repositories.length > 0 && (
					<p>
						{team.repositories
							.map(
								({ nameWithOwner, hiddenFromContributions }) =>
									`${nameWithOwner}${hiddenFromContributions ? " (hidden)" : ""}`,
							)
							.join(", ")}
					</p>
				)}
			</div>
		);
		if (nested) {
			return (
				<section key={team.id} id={`team-${team.id}`} className="space-y-3 border-l pl-4">
					<h4>{name}</h4>
					{context}
					{members}
					{children.map((child) => renderTeam(child, true))}
				</section>
			);
		}
		return (
			<Card key={team.id} id={`team-${team.id}`}>
				<CardHeader>
					<CardTitle className="flex items-center gap-2">
						<h3>{name}</h3>
						{team.hidden && <Badge variant="secondary">Hidden</Badge>}
					</CardTitle>
					{hasText(team.description) && (
						<p className="text-sm text-muted-foreground">{team.description}</p>
					)}
					{context}
				</CardHeader>
				<CardContent className="space-y-4">
					{members}
					{children.map((child) => renderTeam(child, true))}
				</CardContent>
			</Card>
		);
	}

	const visible = topLevel.filter(matching);
	return (
		<Section title="Teams" id="teams">
			<div className="space-y-4">
				<SearchInput
					className="w-full sm:w-64"
					aria-label="Search teams"
					placeholder="Search teams…"
					value={search}
					onChange={(event) => onSearch(event.target.value)}
				/>
				{teams.length === 0 && (
					<p className="text-sm text-muted-foreground">Teams appear after the provider syncs.</p>
				)}
				{teams.length > 0 && visible.length === 0 && (
					<p className="text-sm text-muted-foreground">No teams match.</p>
				)}
				{visible.map((team) => renderTeam(team))}
				{words === "" && (
					<Section title="No team" level={3}>
						<Link
							to="/w/$workspaceSlug/people"
							params={{ workspaceSlug }}
							search={{ all: true, team: "none" }}
						>
							See people without a team
						</Link>
					</Section>
				)}
			</div>
		</Section>
	);
}

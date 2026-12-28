import { Link } from "@tanstack/react-router";
import { UsersRoundIcon } from "lucide-react";
import type { ReactNode } from "react";

import type { TeamInfo } from "@/api/types.gen";
import { RepositoryCard } from "@/areas/workspaces/admin/teams/RepositoryCard";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PeopleLink } from "@/components/patterns/details/PeopleLink";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Item, ItemContent, ItemGroup } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

interface TeamSettings {
	changeTeam: (hidden: boolean) => void;
	changeRepository: (repositoryId: number, hidden: boolean) => void;
	addLabel: (teamId: number, labelId: number) => Promise<void>;
	removeLabel: (teamId: number, labelId: number) => Promise<void>;
	savingTeam: boolean;
	savingRepository?: number;
	savingLabel?: number;
}

interface WorkspaceTeamPageProps {
	workspaceSlug: string;
	state: PanelState<{ team: TeamInfo; subteams: readonly TeamInfo[] }>;
	settings?: TeamSettings;
	activity?: ReactNode;
	activityRepositories?: ReadonlySet<number>;
}

export function WorkspaceTeamPage({
	workspaceSlug,
	state,
	settings,
	activity,
	activityRepositories,
}: WorkspaceTeamPageProps) {
	const team = state.status === "ready" ? state.team : undefined;
	const repositories =
		team?.repositories.filter((repo) => settings !== undefined || !repo.hiddenFromContributions) ??
		[];
	return (
		<PageLayout width="focused">
			<PageHeader
				title={team?.name ?? "Team"}
				back={
					<PageBack
						parent={{ path: `/w/${encodeURIComponent(workspaceSlug)}/people`, name: "People" }}
					/>
				}
				description={team?.description}
				actions={
					team && !team.hidden ? (
						<Button
							variant="outline"
							render={
								<Link
									to="/w/$workspaceSlug/work"
									params={{ workspaceSlug }}
									search={{ view: "workspace", team: String(team.id) }}
								/>
							}
						>
							Team work
						</Button>
					) : undefined
				}
			/>
			{state.status === "loading" && (
				<>
					<Skeleton className="h-28 w-full" />
					<Skeleton className="h-32 w-full" />
				</>
			)}
			{state.status === "error" && (
				<QueryErrorAlert title="We could not load this team" {...state} />
			)}
			{state.status === "ready" && (
				<>
					<Section
						title="Members"
						actions={
							state.team.htmlUrl === undefined ? undefined : (
								<InlineLink external href={state.team.htmlUrl}>
									View on provider
								</InlineLink>
							)
						}
					>
						{state.team.members.length === 0 ? (
							<EmptyState
								variant="plain"
								headingLevel={3}
								icon={<UsersRoundIcon />}
								title="No team members"
							/>
						) : (
							<ItemGroup render={<ul />} variant="outline">
								{state.team.members.map((member) => (
									<Item render={<li />} key={member.id} variant="row">
										<ItemContent>
											<PeopleLink
												subject={{ kind: "person", name: member.name, avatarUrl: member.avatarUrl }}
												render={
													<Link
														to="/w/$workspaceSlug/people/$personId"
														params={{ workspaceSlug, personId: `scm-${member.id}` }}
													/>
												}
											/>
										</ItemContent>
									</Item>
								))}
							</ItemGroup>
						)}
					</Section>
					{state.subteams.length > 0 && (
						<Section title="Subteams">
							<ItemGroup render={<ul />} variant="outline">
								{state.subteams.map((subteam) => (
									<Item render={<li />} key={subteam.id} variant="row">
										<ItemContent>
											<PeopleLink
												subject={{ kind: "team", name: subteam.name }}
												render={
													<Link
														to="/w/$workspaceSlug/teams/$teamId"
														params={{ workspaceSlug, teamId: String(subteam.id) }}
													/>
												}
											/>
										</ItemContent>
									</Item>
								))}
							</ItemGroup>
						</Section>
					)}
					<Section
						title="Repositories"
						description={
							state.team.hidden
								? "This team is hidden from workspace activity."
								: "Hiding a repository removes it from this team’s activity and from the repositories Hephaestus can use in this workspace’s conversations."
						}
						actions={
							settings ? (
								<Button
									variant="outline"
									pending={settings.savingTeam}
									onClick={() => settings.changeTeam(!state.team.hidden)}
								>
									{state.team.hidden ? "Show team" : "Hide team"}
								</Button>
							) : undefined
						}
					>
						{repositories.length === 0 ? (
							<p className="text-sm text-muted-foreground">No repositories to show.</p>
						) : (
							<ItemGroup render={<ul />} variant="outline">
								{repositories.map((repo) => (
									<RepositoryCard
										key={repo.id}
										repository={repo}
										team={state.team}
										catalogLabels={repo.labels ?? []}
										outsideActivity={
											activityRepositories !== undefined && !activityRepositories.has(repo.id)
										}
										onToggleVisibility={
											settings && ((hidden) => settings.changeRepository(repo.id, hidden))
										}
										visibilityPending={settings?.savingRepository === repo.id}
										isLabelPending={settings && ((id) => settings.savingLabel === id)}
										onAddLabel={settings?.addLabel}
										onRemoveLabel={settings?.removeLabel}
									/>
								))}
							</ItemGroup>
						)}
					</Section>
					{activity}
				</>
			)}
		</PageLayout>
	);
}

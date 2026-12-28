import { Link } from "@tanstack/react-router";
import { UsersRoundIcon } from "lucide-react";
import type { ReactNode, ReactElement } from "react";
import { ManagePage } from "@/components/patterns/page/ManagePage";

import type { TeamInfo, MemberWork as MemberWorkRecord } from "@/api/types.gen";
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
import { teamScope } from "@/lib/team-work";
import { AwaitingReview, MemberWork } from "./MemberWork";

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
	manage?: boolean;
	manageButton?: ReactElement;
	activity?: ReactNode;
	memberWork?: readonly MemberWorkRecord[];
	teams?: readonly TeamInfo[];
	memberWorkError?: ReactNode;
	activityRepositories?: ReadonlySet<number>;
}

export function WorkspaceTeamPage({
	workspaceSlug,
	state,
	settings,
	manage = false,
	manageButton,
	activity,
	teams,
	memberWork,
	memberWorkError,
	activityRepositories,
}: WorkspaceTeamPageProps) {
	const team = state.status === "ready" ? state.team : undefined;
	const byMember = new Map(memberWork?.map((row) => [row.userId, row.work]));
	const repositories =
		team?.repositories.filter((repo) => settings !== undefined || !repo.hiddenFromContributions) ??
		[];
	const visibilityNote = manage
		? "Hiding a repository excludes it from this team’s activity and prevents Hephaestus from using it in workspace conversations."
		: undefined;
	const repositorySection =
		state.status === "ready" ? (
			<Section
				title="Repositories"
				description={
					state.team.hidden ? "This team is hidden from workspace activity." : visibilityNote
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
					<p className="text-sm text-muted-foreground">No repositories to show</p>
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
		) : null;
	if (manage) {
		return (
			<ManagePage
				title={team ? `Manage ${team.name}` : "Manage team"}
				width="focused"
				backTo={{
					name: team?.name ?? "Team",
					render: (
						<Link
							to="/w/$workspaceSlug/teams/$teamId"
							search
							params={{ workspaceSlug, teamId: String(team?.id ?? "") }}
						/>
					),
				}}
			>
				{state.status === "loading" && (
					<>
						<Skeleton className="h-28 w-full" />
						<Skeleton className="h-32 w-full" />
					</>
				)}
				{state.status === "error" && <QueryErrorAlert title="Couldn’t load this team" {...state} />}
				{repositorySection}
			</ManagePage>
		);
	}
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
					<>
						{team && !team.hidden ? (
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
						) : undefined}
						{manageButton}
					</>
				}
			/>
			{state.status === "loading" && (
				<>
					<Skeleton className="h-28 w-full" />
					<Skeleton className="h-32 w-full" />
				</>
			)}
			{state.status === "error" && <QueryErrorAlert title="Couldn’t load this team" {...state} />}
			{state.status === "ready" && (
				<>
					{memberWorkError}
					{memberWork && (
						<AwaitingReview
							workspaceSlug={workspaceSlug}
							{...teamScope(state.team, teams ?? [])}
							work={memberWork}
						/>
					)}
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
									<Item
										render={<li />}
										key={member.id}
										variant="row"
										className="grid grid-cols-1 sm:grid-cols-[minmax(10rem,1fr)_minmax(0,3fr)]"
									>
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
										<ItemContent>
											<MemberWork work={byMember.get(member.id)} />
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
														search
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
					{repositorySection}
					{activity}
				</>
			)}
		</PageLayout>
	);
}

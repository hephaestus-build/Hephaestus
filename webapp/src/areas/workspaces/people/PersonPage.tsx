import { Link } from "@tanstack/react-router";
import type { ReactElement, ReactNode } from "react";

import type { WorkspacePerson } from "@/api/types.gen";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PeopleLink } from "@/components/patterns/details/PeopleLink";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PersonAvatar } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Item, ItemContent, ItemGroup } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

interface PersonPageProps {
	workspaceSlug: string;
	state: PanelState<{ person: WorkspacePerson }>;
	own: boolean;
	work?: ReactNode;
	workRestricted?: boolean;
	adminActions?: ReactElement;
	workActions?: ReactElement;
	backToWork?: boolean;
}

export function PersonPage({
	workspaceSlug,
	state,
	own,
	work,
	workRestricted,
	workActions,
	backToWork,
	adminActions,
}: PersonPageProps) {
	const person = state.status === "ready" ? state.person : undefined;
	return (
		<PageLayout width="focused">
			<PageHeader
				title={person?.name ?? "Person"}
				back={
					<PageBack
						parent={{ path: `/w/${encodeURIComponent(workspaceSlug)}/people`, name: "People" }}
						alternateParent={
							backToWork === true
								? { path: `/w/${encodeURIComponent(workspaceSlug)}/work`, name: "Work" }
								: undefined
						}
					/>
				}
				status={person?.formerMember === true ? "Former member" : undefined}
				actions={
					own ? (
						<>
							<Button
								variant="outline"
								render={
									<Link
										to="/w/$workspaceSlug/work"
										params={{ workspaceSlug }}
										search={{ view: "yours" }}
									/>
								}
							>
								Your work
							</Button>
							{adminActions}
						</>
					) : (
						adminActions
					)
				}
			/>
			{state.status === "loading" && (
				<>
					<Skeleton className="h-12 w-36" />
					<Skeleton className="h-24 w-full" />
				</>
			)}
			{state.status === "error" && (
				<QueryErrorAlert title="We could not load this person" {...state} />
			)}
			{person && (
				<>
					<div className="flex items-center gap-3">
						<PersonAvatar person={person} size="lg" />
						{person.profileUrl !== undefined && person.login !== undefined && (
							<InlineLink href={person.profileUrl} external>
								{person.login}
							</InlineLink>
						)}
					</div>
					{person.teams.length > 0 && (
						<Section title="Teams">
							<ItemGroup render={<ul />} variant="outline">
								{person.teams.map((team) => (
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
										</ItemContent>
									</Item>
								))}
							</ItemGroup>
						</Section>
					)}
					<Section title="Work" actions={workActions}>
						{work ?? (
							<p className="text-sm text-muted-foreground">
								{workRestricted === true
									? "Only workspace members can see work."
									: "No work to show."}
							</p>
						)}
					</Section>
				</>
			)}
		</PageLayout>
	);
}

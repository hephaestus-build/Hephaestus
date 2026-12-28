import { CheckCircleIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { ReactElement } from "react";
import { ItemGroup } from "@/components/ui/item";
import { WorkLogRowsSkeleton } from "./ActivityWorkLog";

import type { OpenWork, WorkItem, WorkItemList } from "@/api/types.gen";
import { GitLabCheckCircleIcon } from "@/components/icons/gitlab-icons";
import { Section, sectionTitleVariants } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Badge } from "@/components/ui/badge";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { Skeleton } from "@/components/ui/skeleton";
import { ITEM_KIND, itemKindNoun } from "@/lib/item-kinds";
import type { PanelState } from "@/lib/panel-state";
import type { ProviderType } from "@/lib/provider/provider-terms";
import { andList } from "@/lib/text";

import { ACTIVITY_TONES, providerIcon } from "./activity-tones";
import {
	AUTHORED_GROUPS,
	groupOpenWork,
	OPEN_WORK_GROUP_DEFS,
	OPEN_WORK_GROUPS,
	type OpenWorkGroup,
} from "./open-work-groups";
import { WorkItemRow } from "./WorkItemRow";

/** One person's open work, with the login that decides which reviewer entry is theirs. */
export type OpenWorkState = PanelState<{ openWork: OpenWork; login: string }>;

/**
 * "Request review" on the person's own pull requests and assigned issues, the work they may ask a
 * review of; a request to review someone else's work never offers it.
 */
export interface OpenWorkReviewNow {
	onReviewNow: (work: WorkItem) => void;
	/** The ids of the work a review is being asked for, each until its answer arrives. */
	requesting?: ReadonlySet<number>;
}

export interface OpenWorkSectionsProps {
	reviews?: ReactElement;
	state: OpenWorkState;
	providerType: ProviderType;
	reviewNow?: OpenWorkReviewNow;
	feedbackLink?: (workId: number) => ReactElement | undefined;
}

const NOTHING_ICON = providerIcon(CheckCircleIcon, GitLabCheckCircleIcon);

const COUNTED = OPEN_WORK_GROUPS.filter((group) => OPEN_WORK_GROUP_DEFS[group].counted);
const WAITING = OPEN_WORK_GROUPS.filter(
	(group) => group !== "approved" && !OPEN_WORK_GROUP_DEFS[group].counted,
);

/**
 * What is open right now, grouped by the action it needs, as GitHub's pull request inbox and
 * GitLab's merge request homepage group it: requests, changes and assigned issues first.
 * Approval does not imply a request to merge. A request other reviewers covered waits below.
 */
export function OpenWorkSections({
	reviews,
	state,
	providerType,
	reviewNow,
	feedbackLink,
}: OpenWorkSectionsProps) {
	const NothingIcon = NOTHING_ICON(providerType);
	if (state.status === "error") {
		return (
			<>
				<Section size="lg" title="Needs your attention">
					<QueryErrorAlert
						error={state.error}
						title="Couldn’t load open work"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				</Section>
				{reviews}
			</>
		);
	}
	const ready =
		state.status === "ready"
			? { ...state, groups: groupOpenWork(state.openWork, state.login) }
			: undefined;
	return (
		<>
			<Section size="lg" title="Needs your attention">
				{ready ? (
					<div className="space-y-4">
						<GroupLists
							groups={COUNTED}
							items={ready.groups}
							providerType={providerType}
							login={ready.login}
							reviewNow={reviewNow}
							feedbackLink={feedbackLink}
						/>
						{ready.openWork.issues.content.length > 0 && (
							<Section title="Assigned issues" level={3} size="sm">
								<WorkList
									items={ready.openWork.issues.content}
									providerType={providerType}
									login={ready.login}
									reviewNow={reviewNow}
									feedbackLink={feedbackLink}
									empty="No assigned issues"
								/>
								<Truncation lists={[{ list: ready.openWork.issues, of: "your assigned issues" }]} />
							</Section>
						)}
						{ready.openWork.issues.content.length === 0 &&
							COUNTED.every((group) => ready.groups[group].length === 0) && (
								<div className="space-y-1 text-sm text-muted-foreground">
									<p className="flex items-center gap-2">
										<NothingIcon
											size={16}
											className={cn("shrink-0", ACTIVITY_TONES.success.text)}
										/>
										Nothing needs your attention
									</p>
								</div>
							)}
						<Truncation
							lists={[
								{ list: ready.openWork.reviewRequests, of: "your review requests" },
								{ list: ready.openWork.teamReviewRequests, of: "your teams’ review requests" },
								{
									list: ready.openWork.pullRequests,
									of: `your open ${itemKindNoun(ITEM_KIND.pullRequest, 2, providerType)}`,
								},
							]}
						/>
					</div>
				) : (
					<GroupSkeleton rows={2} />
				)}
			</Section>
			{reviews}
			{ready && ready.groups.approved.length > 0 && (
				<Section title="Approved" size="lg">
					<WorkList
						items={ready.groups.approved}
						providerType={providerType}
						login={ready.login}
						reviewNow={reviewNow}
						feedbackLink={feedbackLink}
						empty=""
					/>
				</Section>
			)}
			{ready && (
				<WaitingOnOthers
					items={ready.groups}
					providerType={providerType}
					login={ready.login}
					reviewNow={reviewNow}
					feedbackLink={feedbackLink}
				/>
			)}
		</>
	);
}

interface GroupListsProps {
	groups: readonly OpenWorkGroup[];
	items: Record<OpenWorkGroup, WorkItem[]>;
	providerType: ProviderType;
	login: string;
	reviewNow?: OpenWorkReviewNow;
	feedbackLink?: (workId: number) => ReactElement | undefined;
}

/** Each group that holds anything, as a subsection heading over its bordered list. */
function GroupLists({
	groups,
	items,
	providerType,
	login,
	reviewNow,
	feedbackLink,
}: GroupListsProps) {
	return groups
		.filter((group) => items[group].length > 0)
		.map((group) => {
			const def = OPEN_WORK_GROUP_DEFS[group];
			const Icon = def.icon(providerType);
			const count = items[group].length;
			return (
				<div key={group} className="space-y-2">
					<h3 className={cn(sectionTitleVariants({ size: "sm" }), "flex items-center gap-2")}>
						<Icon size={16} className={cn("shrink-0", ACTIVITY_TONES[def.tone].text)} />
						{def.label}
						<Badge variant="secondary">{count}</Badge>
					</h3>
					<WorkList
						items={items[group]}
						providerType={providerType}
						login={login}
						reviewNow={AUTHORED_GROUPS.has(group) ? reviewNow : undefined}
						feedbackLink={AUTHORED_GROUPS.has(group) ? feedbackLink : undefined}
					/>
				</div>
			);
		});
}

/**
 * Where the server lists only the most recently updated of a person's review requests, pull
 * requests or assigned issues, one line says so, with the number it listed, since the groups are
 * drawn from those lists and cannot know what lies past them.
 */
function Truncation({ lists }: { lists: readonly { list: WorkItemList; of: string }[] }) {
	const cut = lists
		.filter(({ list }) => list.hasMore)
		.map(({ list, of }) => `${list.content.length} most recently updated of ${of}`);
	if (cut.length === 0) {
		return null;
	}
	return <p className="text-sm text-muted-foreground">Showing the {andList.format(cut)}.</p>;
}

/** What waits on someone else, folded under one count until the reader asks for it. */
function WaitingOnOthers({ items, ...rest }: Omit<GroupListsProps, "groups">) {
	const count = WAITING.reduce((sum, group) => sum + items[group].length, 0);
	if (count === 0) {
		return null;
	}
	return (
		<Collapsible>
			<CollapsibleSummary>
				Waiting on others
				<span className="text-muted-foreground tabular-nums">· {count}</span>
			</CollapsibleSummary>
			<CollapsibleContent className="space-y-4 pt-2">
				<GroupLists groups={WAITING} items={items} {...rest} />
			</CollapsibleContent>
		</Collapsible>
	);
}

function WorkList({
	items,
	providerType,
	login,
	reviewNow,
	feedbackLink,
	empty,
}: {
	items: WorkItem[];
	providerType: ProviderType;
	login: string;
	reviewNow?: OpenWorkReviewNow;
	feedbackLink?: (workId: number) => ReactElement | undefined;
	/** What an empty list says in one line; a group with nothing in it is not drawn at all. */
	empty?: string;
}) {
	if (items.length === 0) {
		return <p className="text-sm text-muted-foreground">{empty}</p>;
	}
	return (
		<ItemGroup variant="outline" render={<ul />}>
			{items.map((work) => (
				<WorkItemRow
					key={work.id}
					work={work}
					providerType={providerType}
					login={login}
					feedbackLink={feedbackLink?.(work.id)}
					reviewNow={
						reviewNow && {
							onReviewNow: () => reviewNow.onReviewNow(work),
							asking: reviewNow.requesting?.has(work.id) === true,
						}
					}
				/>
			))}
		</ItemGroup>
	);
}

/** A group's shape while open work loads: its header and a bordered list of rows. */
function GroupSkeleton({ rows }: { rows: number }) {
	return (
		<div aria-busy="true" className="space-y-2">
			<span className="sr-only">Loading open work…</span>
			<div aria-hidden className="space-y-2">
				<Skeleton className="h-4 w-36" />
				<WorkLogRowsSkeleton rows={rows} />
			</div>
		</div>
	);
}

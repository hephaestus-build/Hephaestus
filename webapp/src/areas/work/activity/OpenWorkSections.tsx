import { cn } from "cn";
import { CircleCheckIcon } from "lucide-react";
import { ItemGroup } from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { WorkLogRowsSkeleton } from "./ActivityWorkLog";

import type { OpenWork, WorkItem, WorkItemList } from "@/api/types.gen";
import { Section, sectionTitleVariants } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Badge } from "@/components/ui/badge";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { Skeleton } from "@/components/ui/skeleton";
import { providerGrammar } from "@/integrations/items/grammar";
import { ItemScope } from "@/integrations/items/ItemReference";
import { groupCount } from "@/integrations/items/phrasing";
import { SourceLabel } from "@/integrations/items/SourceLabel";
import { useWorkGlyph } from "@/integrations/registry";
import { ITEM_KIND, workNames } from "@/lib/item-kinds";
import { isAvailableReference } from "@/lib/item-reference";
import type { PanelState } from "@/lib/panel-state";
import { andList } from "@/lib/text";

import { ACTIVITY_TONES } from "./activity-tones";
import {
	AUTHORED_GROUPS,
	bySource,
	groupOpenWork,
	OPEN_WORK_GROUP_DEFS,
	OPEN_WORK_GROUPS,
	type OpenWorkGroup,
	type OpenWorkSource,
} from "./open-work-groups";
import { WorkItemRow } from "./WorkItemRow";

/** One person's open work, with the viewer ID that identifies their own reviews. */
export type OpenWorkState = PanelState<{ openWork: OpenWork }>;

/**
 * "Request review" on the person's own pieces of work and assigned issues, the work they may ask a
 * review of; a request to review someone else's work never offers it.
 */
export interface OpenWorkReviewNow {
	onReviewNow: (work: WorkItem) => void;
	/** The ids of the work a review is being asked for, each until its answer arrives. */
	requesting?: ReadonlySet<number>;
}

export interface OpenWorkSectionsProps {
	state: OpenWorkState;
	reviewNow?: OpenWorkReviewNow;
}

const COUNTED = OPEN_WORK_GROUPS.filter((group) => OPEN_WORK_GROUP_DEFS[group].counted);
const WAITING = OPEN_WORK_GROUPS.filter((group) => !OPEN_WORK_GROUP_DEFS[group].counted);
const grammar = providerGrammar({ kinds: [] });

/** Review requests that other reviewers covered stay available under Waiting on others. */
export function OpenWorkSections({ state, reviewNow }: OpenWorkSectionsProps) {
	if (state.status === "error") {
		return (
			<Section size="lg" title="Needs you">
				<QueryErrorAlert
					error={state.error}
					title="We could not load open work"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			</Section>
		);
	}
	const ready =
		state.status === "ready" ? { ...state, groups: groupOpenWork(state.openWork) } : undefined;
	return (
		<ItemScope
			items={
				ready
					? [...Object.values(ready.groups).flat(), ...ready.openWork.issues.content].map(
							(work) => work.reference,
						)
					: []
			}
		>
			<Section size="lg" title="Needs you">
				{ready ? (
					<div className="space-y-4">
						<GroupLists
							groups={COUNTED}
							items={ready.groups}
							viewerId={ready.openWork.viewerId}
							reviewNow={reviewNow}
						/>
						{COUNTED.every((group) => ready.groups[group].length === 0) && (
							<div className="space-y-1 text-sm text-muted-foreground">
								<p className="flex items-center gap-2">
									<CircleCheckIcon size={16} className={cn("shrink-0", ACTIVITY_TONES.success)} />
									Nothing needs you
								</p>
								{/* The server leaves out work whose repository it cannot confirm, and does not say so. */}
								<p>Hephaestus checks which work you can access before showing it here.</p>
							</div>
						)}
						<WaitingOnOthers
							items={ready.groups}
							viewerId={ready.openWork.viewerId}
							reviewNow={reviewNow}
						/>
						<Truncation
							lists={[
								{ list: ready.openWork.reviewRequests, of: "your review requests" },
								{ list: ready.openWork.teamReviewRequests, of: "your shared review requests" },
								{
									list: ready.openWork.pullRequests,
									of: "your open work",
								},
							]}
						/>
					</div>
				) : (
					<GroupSkeleton rows={2} />
				)}
			</Section>
			<Section size="lg" title="Assigned issues">
				{ready ? (
					<div className="space-y-4">
						<WorkList
							items={ready.openWork.issues.content}
							viewerId={ready.openWork.viewerId}
							reviewNow={reviewNow}
							empty="No assigned issues to show"
						/>
						<Truncation lists={[{ list: ready.openWork.issues, of: "your assigned issues" }]} />
					</div>
				) : (
					<GroupSkeleton rows={1} />
				)}
			</Section>
		</ItemScope>
	);
}

interface GroupListsProps {
	groups: readonly OpenWorkGroup[];
	items: Record<OpenWorkGroup, WorkItem[]>;
	viewerId: number;
	reviewNow?: OpenWorkReviewNow;
}

/** Each group that holds anything, as a subsection heading over its bordered list. */
function GroupLists({ groups, items, viewerId, reviewNow }: GroupListsProps) {
	return groups
		.filter((group) => items[group].length > 0)
		.map((group) => (
			<WorkList
				key={group}
				group={group}
				items={items[group]}
				viewerId={viewerId}
				reviewNow={AUTHORED_GROUPS.has(group) ? reviewNow : undefined}
			/>
		));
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
	const waiting = WAITING.flatMap((group) => items[group]);
	const count =
		bySource(waiting).size > 1 ? groupCount(waiting.map((item) => item.reference)) : waiting.length;
	if (waiting.length === 0) {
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
	group,
	items,
	viewerId,
	reviewNow,
	empty,
}: {
	group?: OpenWorkGroup;
	items: WorkItem[];
	viewerId: number;
	reviewNow?: OpenWorkReviewNow;
	/** What an empty list says in one line; a group with nothing in it is not drawn at all. */
	empty?: string;
}) {
	if (items.length === 0) {
		return <p className="text-sm text-muted-foreground">{empty}</p>;
	}
	const lists = bySource(items);
	return Array.from(lists, ([key, list]) => (
		<div key={key} className="space-y-2">
			<WorkHeading group={group} list={list} showSource={lists.size > 1} />
			<ItemGroup variant="outline" render={<ul />}>
				{list.items.map((work) => (
					<WorkItemRow
						key={work.id}
						work={work}
						viewerId={viewerId}
						reviewNow={
							reviewNow && {
								onReviewNow: () => reviewNow.onReviewNow(work),
								asking: reviewNow.requesting?.has(work.id) === true,
							}
						}
					/>
				))}
			</ItemGroup>
		</div>
	));
}

function WorkHeading({
	group,
	list: { origin, items, ordinal },
	showSource,
}: {
	group?: OpenWorkGroup;
	list: OpenWorkSource;
	showSource: boolean;
}) {
	const def = group && OPEN_WORK_GROUP_DEFS[group];
	const Icon = useWorkGlyph(def?.kind ?? ITEM_KIND.issue, origin?.provider, def?.state);
	let label = def?.label;
	if (group === "team-requested" && origin) {
		const teams = items.flatMap((item) => item.requestedTeams ?? []).map((team) => team.reference);
		if (teams.every(isAvailableReference)) {
			const team = workNames(teams.map(({ kind, noun }) => ({ key: kind, name: noun })));
			if (team.one !== "work") {
				label = `Requested from your ${team.one}`;
			}
		}
	}
	return (
		<h3 className={cn(sectionTitleVariants({ size: "sm" }), "flex flex-wrap items-center gap-2")}>
			{origin && (
				<Icon aria-hidden size={16} className={cn("shrink-0", def && ACTIVITY_TONES[def.tone])} />
			)}
			{label}
			<Badge variant="secondary">{groupCount(items.map((item) => item.reference))}</Badge>
			{showSource && origin && <SourceLabel source={grammar.source(origin)} />}
			{ordinal !== undefined && (
				<span className="text-xs font-normal text-muted-foreground">{ordinal}</span>
			)}
		</h3>
	);
}

/** A group's shape while open work loads: its header and a bordered list of rows. */
function GroupSkeleton({ rows }: { rows: number }) {
	return (
		<LoadingRegion label="Loading open work…">
			<div className="space-y-2">
				<div className="space-y-2">
					<Skeleton className="h-4 w-36" />
					<WorkLogRowsSkeleton rows={rows} />
				</div>
			</div>
		</LoadingRegion>
	);
}

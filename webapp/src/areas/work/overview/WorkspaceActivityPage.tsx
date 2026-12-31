import { type ReactNode, useContext } from "react";
import type { ActivitySourcePeople, ActivityPeople } from "@/api/types.gen";
import type { OverviewLinks, WorkOverviewData } from "./work-overview";
import { Tool, WorkOverview } from "./WorkOverview";

import { ActivityProvider, useActivityGrammar } from "@/areas/work/activity/activity-grammar";
import { requestNoun } from "@/areas/work/activity/activity-kind-defs";
import { repositoryOptions, repositoryNoun } from "@/areas/work/activity/activity-options";
import { ActivityGroups, type GroupState } from "@/areas/work/activity/ActivityGroups";
import { InfoTip } from "@/components/patterns/content/InfoTip";
import { Section } from "@/components/patterns/page/Section";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { QueryErrorAlert, type ReadRetry } from "@/components/patterns/status/QueryErrorAlert";
import { WorkFrame } from "@/integrations/levels/WorkFrame";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { capitalise } from "@/lib/text";

import { coverageNote } from "@/areas/work/activity/activity-coverage";
import { contributionsNote } from "@/areas/work/activity/activity-people-rows";
import type { ActivityPeriod } from "@/areas/work/activity/activity-period";
import { ActivityPeriodPicker } from "@/areas/work/activity/ActivityPeriodPicker";
import { ActivityPeriodSection } from "@/areas/work/activity/ActivityPeriodSection";
import { ActivityTeamPicker } from "@/areas/work/activity/ActivityTeamPicker";
import type { ActivityWorkLogState } from "@/areas/work/activity/ActivityWorkLog";
import {
	LazyPeopleList,
	LazyWorkLog,
	LazyWorkLogCopy,
} from "@/areas/work/activity/LazyActivityLists";
import {
	type ActivityPeopleState,
	workspacePeopleState,
} from "@/areas/work/activity/workspace-people";

import { WorkspaceTrends } from "@/areas/work/activity/WorkspaceTrends";

/**
 * The overview with the people, or what an address of the page before still names: all people,
 * or all work as one list.
 */
export type WorkView = "overview" | "people" | "all-work";

/** What the team and repository pickers offer: the same in every scope. */
export type ActivityFacets = Pick<ActivityPeople, "teams" | "repositories">;

export interface WorkspaceActivityPageProps extends OverviewLinks {
	toolFilter?: ReactNode;
	itemsOnly?: boolean;
	groups?: GroupState<ActivitySourcePeople>;
	/**
	 * What the sections show beside the people: new contributors, each tool's own counts and its
	 * year. A block whose read is not in is left out.
	 */
	overview: WorkOverviewData;
	/** A read of the overview failed. Its blocks are missing, which is not the same as nothing there. */
	overviewError?: ReadRetry & { error: unknown };
	/** The title's id. The title takes focus when the row whose link had it leaves the people table. */
	headingId: string;
	/** A sync is running, so an empty table may not stay empty. */
	syncing?: boolean;
	view: WorkView;
	/** The work of the page in groups, under the charts. */
	table?: ReactNode;
	period: ActivityPeriod;
	onPeriodChange: (period: ActivityPeriod) => void;
	/** The team's slug; undefined is everyone. */
	team: string | undefined;
	onTeamChange: (team: string | undefined) => void;
	/** Repositories by full path; none is every repository. */
	repo: readonly string[];
	onRepoChange: (repo: string[]) => void;
	byName: boolean;
	onByNameChange: (byName: boolean) => void;
	people: ActivityPeopleState;
	/** The picker options, from cached people or the separate timeline read. */
	facets: ActivityFacets | undefined;
	facetsError?: ReadRetry & { error: unknown };
	/**
	 * The work of everyone in scope. Left out when the read cannot answer the filters: the page
	 * shows no list then, never a wider one.
	 */
	timeline?: ActivityWorkLogState;
}

/** The trends of the one tool of the page, under its name, as the counts of every other tool stand. */
function ToolTrends({ people, period }: Pick<WorkspaceActivityPageProps, "people" | "period">) {
	const tool = useContext(ActivityProvider);
	return (
		<div className="space-y-3">
			{tool !== undefined && <Tool provider={tool} />}
			<WorkspaceTrends
				people={people.status === "ready" ? { ...people, refreshFailure: undefined } : people}
				period={period}
				hideRequests
			/>
		</div>
	);
}

/**
 * Work of the workspace: the charts of the overview, then its work in groups.
 */
export function WorkspaceActivityPage({
	toolFilter,
	itemsOnly = false,
	groups,
	overview,
	overviewError,
	headingId,
	syncing,
	view,
	table,
	period,
	onPeriodChange,
	team,
	onTeamChange,
	repo,
	onRepoChange,
	byName,
	onByNameChange,
	people,
	facets,
	facetsError,
	timeline,
	...links
}: WorkspaceActivityPageProps) {
	const ready = people.status === "ready" ? people.people : undefined;
	const stale = people.status === "ready" && people.stale;
	const grammar = useActivityGrammar();
	const repositories = facets?.repositories ?? [];
	const noun = repositoryNoun(repositories);
	const options = repositoryOptions(repositories, repo);
	const listed = workspacePeopleState(people, groups);
	// Nobody was active, so a chart of this read has nothing to draw.
	const nobody =
		listed.status === "ready" && listed.people.length === 0 && listed.automation.length === 0;
	const peopleList = {
		removedFocusId: headingId,
		syncing,
		byName,
		onByNameChange,
	};
	const contributions = (
		<div className="flex items-center gap-1 text-xs text-muted-foreground">
			How contributions are counted
			<InfoTip label="How contributions are counted">
				{contributionsNote(requestNoun(grammar))}
			</InfoTip>
		</div>
	);
	return (
		<WorkFrame
			title={PAGE_LABELS["workspace-activity"]}
			headingId={headingId}
			filters={
				<>
					{toolFilter}
					{(!itemsOnly || team !== undefined || (facets?.teams.length ?? 0) > 0) && (
						<ActivityTeamPicker teams={facets?.teams} value={team} onChange={onTeamChange} />
					)}
					{!itemsOnly && (
						<FilterToolbar hasFilter={repo.length > 0} onReset={() => onRepoChange([])}>
							{(options.length > 1 || repo.length > 0) && (
								<FacetMultiSelect
									size="sm"
									title={capitalise(noun.one)}
									options={options}
									selected={repo}
									onChange={(repos) => onRepoChange(repos)}
								/>
							)}
						</FilterToolbar>
					)}
				</>
			}
			period={
				<>
					<ActivityPeriodPicker
						period={period}
						onPeriodChange={onPeriodChange}
						updating={
							(view !== "all-work" && stale) || (timeline?.status === "ready" && timeline.stale)
						}
					/>
					{view === "all-work" && timeline && <LazyWorkLogCopy state={timeline} />}
				</>
			}
			summary={
				view === "all-work" &&
				!itemsOnly &&
				ready && (
					<p className="text-sm text-muted-foreground empty:hidden">
						{coverageNote(ready.coverage, noun)}
					</p>
				)
			}
		>
			{facetsError && (
				<QueryErrorAlert title="We could not load activity filters" {...facetsError} />
			)}
			{view === "overview" && (
				<div className="space-y-8">
					<div className="space-y-3">
						{overviewError && (
							<QueryErrorAlert title="We could not load all charts" {...overviewError} />
						)}
						{listed.status === "error" && (
							<QueryErrorAlert title="We could not load trends" {...listed} />
						)}
						<WorkOverview
							state={{ status: "ready", overview }}
							trends={
								itemsOnly || listed.status === "error" || nobody ? undefined : (
									<Section size="md" level={3} title="Trends">
										{groups ? (
											<ActivityGroups state={groups}>
												{(group) => (
													<WorkspaceTrends
														people={{ status: "ready", people: group.people, stale: false }}
														period={period}
														hideRequests
													/>
												)}
											</ActivityGroups>
										) : (
											<ToolTrends people={people} period={period} />
										)}
									</Section>
								)
							}
							{...links}
						/>
					</div>
					{table}
				</div>
			)}
			{view === "people" && (
				<Section size="lg" title="People">
					<LazyPeopleList {...peopleList} state={listed} />
					{contributions}
				</Section>
			)}
			{view === "all-work" && timeline && (
				<ActivityPeriodSection period={period}>
					<LazyWorkLog state={timeline} subject={{ people: "several" }} />
				</ActivityPeriodSection>
			)}
		</WorkFrame>
	);
}

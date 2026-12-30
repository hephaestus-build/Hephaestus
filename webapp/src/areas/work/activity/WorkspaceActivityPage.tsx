import type { ReactNode } from "react";
import type { ActivitySourcePeople, ActivityPeople } from "@/api/types.gen";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { QueryErrorAlert, type ReadRetry } from "@/components/patterns/status/QueryErrorAlert";
import { TabsContent } from "@/components/ui/tabs";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { capitalise } from "@/lib/text";
import { useActivityGrammar } from "./activity-grammar";
import { requestNoun } from "./activity-kind-defs";
import { repositoryOptions, repositoryNoun } from "./activity-options";
import { ActivityGroups, NativeTrends, type GroupState, type SummaryState } from "./ActivityGroups";

import { coverageNote } from "./activity-coverage";
import { contributionsNote } from "./activity-people-rows";
import type { ActivityPeriod } from "./activity-period";
import type { WorkspaceActivityView } from "./activity-search";
import { ActivityAutomationList } from "./ActivityAutomationList";
import {
	type ActivityPeopleState,
	ActivityPeopleTable,
	type PeopleOrder,
} from "./ActivityPeopleTable";
import { ActivityTeamPicker } from "./ActivityTeamPicker";
import { ActivityViews, ActivityPeriodSection } from "./ActivityViews";
import type { ActivityWorkLogState } from "./ActivityWorkLog";
import { LatestActivity } from "./LatestActivity";
import { personLevelLink } from "./people-links";
import { WorkspaceTrends } from "./WorkspaceTrends";

/** What the team and repository pickers offer: the same in every scope. */
export type ActivityFacets = Pick<ActivityPeople, "teams" | "repositories">;

export interface WorkspaceActivityPageProps {
	toolFilter?: ReactNode;
	itemsOnly?: boolean;
	groups?: GroupState<ActivitySourcePeople>;
	summary?: SummaryState;
	/** The title's id. The title takes focus when the row whose link had it leaves the people table. */
	headingId: string;
	/** A sync is running, so an empty table may not stay empty. */
	syncing?: boolean;
	view: WorkspaceActivityView;
	onViewChange: (view: WorkspaceActivityView) => void;
	period: ActivityPeriod;
	onPeriodChange: (period: ActivityPeriod) => void;
	/** The team's slug; undefined is everyone. */
	team: string | undefined;
	onTeamChange: (team: string | undefined) => void;
	/** Repositories by full path; none is every repository. */
	repo: readonly string[];
	onRepoChange: (repo: string[]) => void;
	order: PeopleOrder;
	onOrderChange: (order: PeopleOrder) => void;
	people: ActivityPeopleState;
	/** The picker options, from cached people or the separate timeline read. */
	facets: ActivityFacets | undefined;
	facetsError?: ReadRetry & { error: unknown };
	/** The work of everyone in scope. The People tab also shows the latest items. */
	timeline: ActivityWorkLogState;
}

export function WorkspaceActivityPage({
	toolFilter,
	itemsOnly = false,
	groups,
	summary,
	headingId,
	syncing,
	view: requestedView,
	onViewChange,
	period,
	onPeriodChange,
	team,
	onTeamChange,
	repo,
	onRepoChange,
	order,
	onOrderChange,
	people,
	facets,
	facetsError,
	timeline,
}: WorkspaceActivityPageProps) {
	const ready = people.status === "ready" ? people.people : undefined;
	const stale = people.status === "ready" && people.stale;
	const table = { order, onOrderChange, repo, headingId, syncing };
	const repositories = facets?.repositories ?? [];
	const noun = repositoryNoun(repositories);
	const options = repositoryOptions(repositories, repo);
	const view = itemsOnly && requestedView !== "trends" ? "timeline" : requestedView;
	return (
		<PageLayout>
			<PageHeader
				headingId={headingId}
				title={PAGE_LABELS["workspace-activity"]}
				description={!itemsOnly && ready && coverageNote(ready.coverage, noun)}
			/>
			{facetsError && (
				<QueryErrorAlert title="We could not load activity filters" {...facetsError} />
			)}
			<ActivityViews
				view={view}
				onViewChange={onViewChange}
				itemsOnly={itemsOnly}
				subject={{ people: "several" }}
				timeline={timeline}
				filters={
					<>
						{toolFilter}
						{(!itemsOnly || team !== undefined || (facets?.teams.length ?? 0) > 0) && (
							<ActivityTeamPicker teams={facets?.teams} value={team} onChange={onTeamChange} />
						)}
						{!itemsOnly && (
							<>
								<FilterToolbar hasFilter={repo.length > 0} onReset={() => onRepoChange([])}>
									{(options.length > 1 || repo.length > 0) && (
										<FacetMultiSelect
											title={capitalise(noun.one)}
											options={options}
											selected={repo}
											onChange={(repos) => onRepoChange(repos)}
										/>
									)}
								</FilterToolbar>
							</>
						)}
					</>
				}
				period={period}
				onPeriodChange={onPeriodChange}
				updating={
					(view !== "timeline" && stale) ||
					(view !== "trends" && timeline.status === "ready" && timeline.stale)
				}
			>
				<TabsContent value="trends">
					<div className="space-y-8">
						<ActivityPeriodSection period={period}>
							{!itemsOnly &&
								(groups ? (
									<ActivityGroups state={groups}>
										{(group) => (
											<Trends
												people={{ status: "ready", people: group.people, stale: false }}
												period={period}
											/>
										)}
									</ActivityGroups>
								) : (
									<Trends people={people} period={period} />
								))}
							{summary && <NativeTrends state={summary} period={period} />}
						</ActivityPeriodSection>
					</div>
				</TabsContent>
				<TabsContent value="people" keepMounted={people.status === "ready"}>
					<div className="space-y-8">
						{groups ? (
							<ActivityGroups state={groups}>
								{(group, label) => (
									<Contributors
										tool={label}
										{...table}
										people={{ status: "ready", people: group.people, stale: false }}
									/>
								)}
							</ActivityGroups>
						) : (
							<Contributors
								{...table}
								people={people}
								latest={view === "people" && <LatestActivity state={timeline} />}
							/>
						)}
						{groups && view === "people" && <LatestActivity state={timeline} />}
					</div>
				</TabsContent>
			</ActivityViews>
		</PageLayout>
	);
}
function Trends({ people, period }: Pick<WorkspaceActivityPageProps, "people" | "period">) {
	const grammar = useActivityGrammar();
	return (
		<>
			<p className="mb-3 max-w-2xl text-sm text-pretty text-muted-foreground">
				{contributionsNote(requestNoun(grammar))}
			</p>
			<WorkspaceTrends people={people} period={period} />
		</>
	);
}
function Contributors({
	tool,
	latest,
	people,
	order,
	onOrderChange,
	repo,
	headingId,
	syncing,
}: { tool?: string; latest?: ReactNode } & Pick<
	WorkspaceActivityPageProps,
	"people" | "order" | "onOrderChange" | "repo" | "headingId" | "syncing"
>) {
	const grammar = useActivityGrammar();
	const ready = people.status === "ready" ? people.people : undefined;
	const stale = people.status === "ready" && people.stale;
	return (
		<div className="space-y-8">
			<Section
				size="lg"
				title={
					<>Activity by person{tool !== undefined && <span className="sr-only"> on {tool}</span>}</>
				}
				description={contributionsNote(requestNoun(grammar))}
			>
				<ActivityPeopleTable
					state={people}
					audience="members"
					order={order}
					onOrderChange={onOrderChange}
					repo={repo}
					personLink={personLevelLink}
					removedFocusId={headingId}
					syncing={syncing}
				/>
			</Section>
			{latest}
			{ready && ready.automation.length > 0 && (
				<Section
					size="lg"
					title={<>Automation{tool !== undefined && <span className="sr-only"> on {tool}</span>}</>}
					description="Bots and accounts treated as automation, counted apart from people."
				>
					<div aria-busy={stale || undefined} data-stale={stale}>
						<ActivityAutomationList automation={ready.automation} people={ready.people} />
					</div>
				</Section>
			)}
		</div>
	);
}

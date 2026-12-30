import type { ReactNode } from "react";
import type { ActivityPeople } from "@/api/types.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { QueryErrorAlert, type ReadRetry } from "@/components/patterns/status/QueryErrorAlert";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { capitalise } from "@/lib/text";
import { useActivityGrammar } from "./activity-grammar";
import { requestNoun } from "./activity-kind-defs";
import { repositoryOptions, repositoryNoun } from "./activity-options";

import { coverageNote } from "./activity-coverage";
import { contributionsNote } from "./activity-people-rows";
import { type ActivityPeriod, periodLabel } from "./activity-period";
import type { WorkspaceActivityView } from "./activity-search";
import { ActivityAutomationList } from "./ActivityAutomationList";
import {
	type ActivityPeopleState,
	ActivityPeopleTable,
	type PeopleOrder,
} from "./ActivityPeopleTable";
import { ActivityPeriodPicker } from "./ActivityPeriodPicker";
import { ActivityTeamPicker } from "./ActivityTeamPicker";
import type { ActivityWorkLogState } from "./ActivityWorkLog";
import { LatestActivity } from "./LatestActivity";
import { personLevelLink } from "./people-links";
import { ActivityItemsSection } from "./PersonActivitySections";
import { WorkspaceTrends } from "./WorkspaceTrends";

/** What the team and repository pickers offer: the same in every scope. */
export type ActivityFacets = Pick<ActivityPeople, "teams" | "repositories">;

export interface WorkspaceActivityPageProps {
	sourcePicker?: ReactNode;
	itemsOnly?: boolean;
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
	sourcePicker,
	itemsOnly = false,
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
	const grammar = useActivityGrammar();
	const ready = people.status === "ready" ? people.people : undefined;
	const stale = people.status === "ready" && people.stale;
	const repositories = facets?.repositories ?? [];
	const noun = repositoryNoun(repositories);
	const options = repositoryOptions(repositories, repo);
	const view = itemsOnly ? "timeline" : requestedView;
	const items = (
		<ActivityItemsSection
			level={2}
			title={periodLabel(period)}
			workLog={timeline}
			subject={{ people: "several" }}
		/>
	);
	return (
		<PageLayout>
			<PageHeader
				headingId={headingId}
				title={PAGE_LABELS["workspace-activity"]}
				description={!itemsOnly && ready && coverageNote(ready.coverage, noun)}
			/>
			{!itemsOnly && facetsError && (
				<QueryErrorAlert title="We could not load activity filters" {...facetsError} />
			)}
			<div className="flex flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-center sm:justify-between">
				<div className="flex min-w-0 flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-center">
					{sourcePicker}
					{!itemsOnly && (
						<>
							<ActivityTeamPicker teams={facets?.teams} value={team} onChange={onTeamChange} />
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
				</div>
				<ActivityPeriodPicker
					period={period}
					onPeriodChange={onPeriodChange}
					updating={
						(view !== "timeline" && stale) ||
						(view !== "trends" && timeline.status === "ready" && timeline.stale)
					}
				/>
			</div>
			{itemsOnly ? (
				items
			) : (
				<Tabs<WorkspaceActivityView>
					value={view}
					onValueChange={(next) => {
						if (next !== null) {
							onViewChange(next);
						}
					}}
				>
					<TabsList variant="line" aria-label="Work of the workspace">
						<TabsTrigger value="timeline">By item</TabsTrigger>
						<TabsTrigger value="trends">Trends</TabsTrigger>
						<TabsTrigger value="people">People</TabsTrigger>
					</TabsList>
					<TabsContent value="timeline">{items}</TabsContent>
					<TabsContent value="trends">
						<Section
							size="lg"
							title={periodLabel(period)}
							description={contributionsNote(requestNoun(grammar))}
						>
							<WorkspaceTrends people={people} period={period} />
						</Section>
					</TabsContent>
					<TabsContent value="people" keepMounted={people.status === "ready"}>
						<div className="space-y-8">
							<Section
								size="lg"
								title="Activity by person"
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
							{/* The panel stays mounted for its search; its rows would repeat the timeline's. */}
							{view === "people" && <LatestActivity state={timeline} />}
							{ready && ready.automation.length > 0 && (
								<Section
									size="lg"
									title="Automation"
									description="Bots and accounts treated as automation, counted apart from people."
								>
									<div aria-busy={stale || undefined} data-stale={stale}>
										<ActivityAutomationList automation={ready.automation} people={ready.people} />
									</div>
								</Section>
							)}
						</div>
					</TabsContent>
				</Tabs>
			)}
		</PageLayout>
	);
}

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
import type { ActivityPeriod } from "./activity-period";
import type { WorkspaceActivityView } from "./activity-search";
import { ActivityAutomationList } from "./ActivityAutomationList";
import {
	type ActivityPeopleState,
	ActivityPeopleTable,
	type PeopleOrder,
} from "./ActivityPeopleTable";
import { ActivityPeriodPicker } from "./ActivityPeriodPicker";
import { ActivityTeamPicker } from "./ActivityTeamPicker";
import { ActivityWorkLog, type ActivityWorkLogState } from "./ActivityWorkLog";
import { CopyWorkAction } from "./CopyWorkAction";
import { LatestActivity } from "./LatestActivity";
import { personLevelLink } from "./people-links";

/** What the team and repository pickers offer: the same in every scope. */
export type ActivityFacets = Pick<ActivityPeople, "teams" | "repositories">;

export interface WorkspaceActivityPageProps {
	sourcePicker?: ReactNode;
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
	/** The work of everyone in scope. Its newest rows open the overview. */
	timeline: ActivityWorkLogState;
}

/**
 * What happened in the workspace, or in one team, in a period: the most recently updated work, everyone who
 * contributed with their own last work, the automation apart from the people, and the timeline of the
 * work.
 */
export function WorkspaceActivityPage({
	sourcePicker,
	headingId,
	syncing,
	view,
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
	return (
		<PageLayout>
			<PageHeader
				headingId={headingId}
				title={PAGE_LABELS["workspace-activity"]}
				description={ready && coverageNote(ready.coverage, noun)}
			/>
			{facetsError && (
				<QueryErrorAlert title="We could not load activity filters" {...facetsError} />
			)}
			<div className="flex flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-center sm:justify-between">
				<div className="flex min-w-0 flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-center">
					{sourcePicker}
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
				</div>
				<ActivityPeriodPicker
					period={period}
					onPeriodChange={onPeriodChange}
					updating={(view === "people" && stale) || (timeline.status === "ready" && timeline.stale)}
				/>
			</div>
			<Tabs
				value={view}
				onValueChange={(next: unknown) => {
					if (next === "people" || next === "timeline") {
						onViewChange(next);
					}
				}}
			>
				<TabsList aria-label="Work of the workspace">
					<TabsTrigger value="people">Overview</TabsTrigger>
					<TabsTrigger value="timeline">Timeline</TabsTrigger>
				</TabsList>
				<TabsContent value="people" keepMounted>
					<div className="space-y-8">
						{/* The panel stays mounted for its search; its rows would repeat the timeline's. */}
						{view === "people" && <LatestActivity state={timeline} />}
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
				<TabsContent value="timeline">
					<Section
						size="lg"
						title="Timeline"
						actions={
							timeline.status === "ready" &&
							timeline.items.length > 0 &&
							timeline.copy !== undefined ? (
								<CopyWorkAction {...timeline.copy} />
							) : undefined
						}
					>
						<ActivityWorkLog state={timeline} subject={{ people: "several" }} />
					</Section>
				</TabsContent>
			</Tabs>
		</PageLayout>
	);
}

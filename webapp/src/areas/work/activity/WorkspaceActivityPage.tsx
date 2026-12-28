import type { ReactNode } from "react";
import type { ActivityPeople, UserInfo } from "@/api/types.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { QueryErrorAlert, type ReadRetry } from "@/components/patterns/status/QueryErrorAlert";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import {
	getProviderTerms,
	projectActivityLabel,
	type ProviderType,
} from "@/lib/provider/provider-terms";

import { coverageNote } from "./activity-coverage";
import { contributionsNote } from "./activity-people-rows";
import type { ActivityPeriod } from "./activity-period";
import type { WorkspaceActivityView } from "./activity-search";
import { ActivityAutomationList } from "./ActivityAutomationList";
import {
	type ActivityPeopleState,
	type ActivityPeopleTableProps,
	ActivityPeopleTable,
	type PeopleOrder,
} from "./ActivityPeopleTable";
import { ActivityPeriodPicker } from "./ActivityPeriodPicker";
import { ActivityTeamPicker } from "./ActivityTeamPicker";
import {
	ActivityWorkLog,
	type ActivityWorkLogItem,
	type ActivityWorkLogState,
} from "./ActivityWorkLog";
import { CopyWorkAction } from "./CopyWorkAction";
import { LatestActivity } from "./LatestActivity";

/** What the team and repository pickers offer: the same in every scope. */
export type ActivityFacets = Pick<ActivityPeople, "teams" | "repositories">;

export interface WorkspaceActivityPageProps {
	/** The title's id. The title takes focus when the row whose link had it leaves the people table. */
	headingId: string;
	/** A sync is running, so an empty table may not stay empty. */
	syncing?: boolean;
	view: WorkspaceActivityView;
	onViewChange: (view: WorkspaceActivityView) => void;
	providerType: ProviderType;
	period: ActivityPeriod;
	onPeriodChange: (period: ActivityPeriod) => void;
	/** The selected team id. */
	team: string | undefined;
	onTeamChange: (team: string | undefined) => void;
	teamSummary?: ReactNode;
	personLink: ActivityPeopleTableProps["personLink"];
	automationLink?: (person: UserInfo) => ReactNode;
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
	weeklySummary?: ReactNode;
	scopedTimelineNotice?: ReactNode;
	workEvents?: (item: ActivityWorkLogItem) => ReactNode;
}

/**
 * What happened in the workspace, or in one team, in a period: the most recently updated work, everyone who
 * contributed with their own last work, the automation apart from the people, and the timeline of the
 * work.
 */
export function WorkspaceActivityPage({
	headingId,
	syncing,
	view,
	onViewChange,
	providerType,
	period,
	onPeriodChange,
	team,
	onTeamChange,
	teamSummary,
	personLink,
	automationLink,
	repo,
	onRepoChange,
	order,
	onOrderChange,
	people,
	facets,
	facetsError,
	timeline,
	weeklySummary,
	scopedTimelineNotice,
	workEvents,
}: WorkspaceActivityPageProps) {
	const ready = people.status === "ready" ? people.people : undefined;
	const stale = people.status === "ready" && people.stale;
	const shared =
		timeline.status === "ready" && !timeline.stale
			? timeline.items.filter((item) => (item.people?.length ?? 0) > 1)
			: [];
	// Unknown URL keys stay available so a repository filter can always be cleared.
	const repositoryKeys = [
		...new Set([...(facets?.repositories ?? []).map(({ key }) => key), ...repo]),
	];
	return (
		<PageLayout>
			<PageHeader
				headingId={headingId}
				title={PAGE_LABELS["workspace-activity"]}
				description={ready && coverageNote(ready.coverage)}
			/>
			{facetsError && (
				<QueryErrorAlert title="We could not load activity filters" {...facetsError} />
			)}
			<div className="flex flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-center sm:justify-between">
				<div className="flex min-w-0 flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-center">
					<ActivityTeamPicker teams={facets?.teams} value={team} onChange={onTeamChange} />
					<FilterToolbar hasFilter={repo.length > 0} onReset={() => onRepoChange([])}>
						{repositoryKeys.length > 1 && (
							<FacetMultiSelect
								title={getProviderTerms(providerType).repository}
								options={repositoryKeys.map((key) => ({ value: key, label: key }))}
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
			{teamSummary}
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
						{view === "people" && weeklySummary}
						{/* The panel stays mounted for its search; its rows would repeat the timeline's. */}
						{view === "people" && (
							<LatestActivity
								state={timeline}
								providerType={providerType}
								personLink={personLink}
							/>
						)}
						{view === "people" && timeline.status === "ready" && shared.length > 0 && (
							<Section
								size="lg"
								title="Who worked together?"
								description="Open a piece of work to see its recorded events. A merge or close counts for the author."
							>
								{workEvents ? (
									<ul className="space-y-2">
										{shared.map((item) => (
											<li key={item.id}>{workEvents(item)}</li>
										))}
									</ul>
								) : (
									<ActivityWorkLog
										state={{ ...timeline, items: shared }}
										providerType={providerType}
										subject={{ people: "several" }}
										personLink={personLink}
									/>
								)}
							</Section>
						)}
						<Section
							size="lg"
							title={`${projectActivityLabel(providerType)} by person`}
							description={contributionsNote(providerType)}
						>
							<ActivityPeopleTable
								state={people}
								providerType={providerType}
								audience="members"
								order={order}
								onOrderChange={onOrderChange}
								repo={repo}
								personLink={personLink}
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
									<ActivityAutomationList
										automation={ready.automation}
										personLink={automationLink}
									/>
								</div>
							</Section>
						)}
					</div>
				</TabsContent>
				<TabsContent value="timeline">
					{scopedTimelineNotice}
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
						<ActivityWorkLog
							state={timeline}
							providerType={providerType}
							subject={{ people: "several" }}
							personLink={personLink}
						/>
					</Section>
				</TabsContent>
			</Tabs>
		</PageLayout>
	);
}

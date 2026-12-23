import { Building2 } from "lucide-react";

import { cn } from "cn";
import type { ActivityPeople } from "@/api/types.gen";
import { FacetMultiSelect } from "@/components/common/FacetMultiSelect";
import { FilterToolbar } from "@/components/common/FilterToolbar";
import { QueryErrorAlert, type ReadRetry } from "@/components/common/QueryErrorAlert";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { Section } from "@/components/layout/Section";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import type { ProviderType } from "@/lib/provider/provider-terms";

import { coverageNote } from "./activity-coverage";
import { contributionsNote } from "./activity-people-rows";
import type { ActivityPeriod } from "./activity-period";
import type { WorkspaceActivityView } from "./activity-search";
import { STALE } from "./activity-tones";
import { ActivityAutomationList } from "./ActivityAutomationList";
import {
	type ActivityPeopleState,
	ActivityPeopleTable,
	type PeopleOrder,
} from "./ActivityPeopleTable";
import { ActivityPeriodPicker } from "./ActivityPeriodPicker";
import { ActivityTeamPicker } from "./ActivityTeamPicker";
import { ActivityWorkLog, type ActivityWorkLogState } from "./ActivityWorkLog";
import { CopyMarkdownButton } from "./CopyMarkdownButton";
import { personLevelLink } from "./people-links";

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
	timeline: ActivityWorkLogState;
}

/**
 * Who contributed to the workspace, or to one team, in a period: everyone in one table that sorts
 * by any count, what is worth a thank-you, the automation apart from the people, and the timeline
 * of the work.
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
	// Unknown URL keys stay available so a repository filter can always be cleared.
	const repositoryKeys = [
		...new Set([...(facets?.repositories ?? []).map(({ key }) => key), ...repo]),
	];
	return (
		<PageLayout className="space-y-8">
			<PageHeader
				headingId={headingId}
				icon={<Building2 />}
				title="Workspace activity"
				description={ready && coverageNote(ready.coverage)}
			/>
			{facetsError && (
				<QueryErrorAlert title="We could not load activity filters" {...facetsError} />
			)}
			<div className="flex flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-center sm:justify-between">
				<ActivityTeamPicker teams={facets?.teams} value={team} onChange={onTeamChange} />
				<FilterToolbar hasFilter={repo.length > 0} onReset={() => onRepoChange([])}>
					{repositoryKeys.length > 1 && (
						<FacetMultiSelect
							title="Repository"
							options={repositoryKeys.map((key) => ({ value: key, label: key }))}
							selected={repo}
							onChange={(repos) => onRepoChange(repos)}
						/>
					)}
				</FilterToolbar>
				<ActivityPeriodPicker
					period={period}
					onPeriodChange={onPeriodChange}
					updating={view === "people" ? stale : timeline.status === "ready" && timeline.stale}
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
				<TabsList aria-label="Workspace activity view">
					<TabsTrigger value="people">People</TabsTrigger>
					<TabsTrigger value="timeline">Timeline</TabsTrigger>
				</TabsList>
				<TabsContent value="people" keepMounted>
					<div className="space-y-8">
						<Section
							size="lg"
							title="Activity by person"
							description={contributionsNote(providerType)}
						>
							<ActivityPeopleTable
								state={people}
								providerType={providerType}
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
								<div aria-busy={stale || undefined} className={cn(stale && STALE)}>
									<ActivityAutomationList automation={ready.automation} />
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
							timeline.onCopy !== undefined ? (
								<CopyMarkdownButton onCopy={timeline.onCopy} />
							) : undefined
						}
					>
						<ActivityWorkLog
							state={timeline}
							providerType={providerType}
							subject={{ people: "several" }}
						/>
					</Section>
				</TabsContent>
			</Tabs>
		</PageLayout>
	);
}

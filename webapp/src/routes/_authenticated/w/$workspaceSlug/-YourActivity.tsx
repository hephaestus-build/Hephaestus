import { useQuery } from "@tanstack/react-query";
import { getRouteApi, Link } from "@tanstack/react-router";
import { type ReactNode, useState } from "react";

import { getWorkspaceOptions } from "@/api/@tanstack/react-query.gen";
import type { Workspace } from "@/api/types.gen";
import { useActiveWorkspaceSlug } from "@/app/access/use-active-workspace";
import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import {
	periodFromSearch,
	periodLabel,
	periodUtcDays,
	previousPeriodLabel,
} from "@/areas/context/items/activity/activity-period";
import { workStack } from "@/areas/context/items/activity/activity-search";
import { sourcesOfTools } from "@/areas/context/items/activity/activity-source";
import {
	allCharts,
	countedTypes,
	usePeriodCounts,
	useYears,
} from "@/areas/context/items/hooks/use-overview-counts";
import { NoCodeAccount } from "@/areas/context/items/NoCodeAccount";
import { overviewFromReads } from "@/areas/context/items/overview/overview-reads";
import { WorkCharts } from "@/areas/context/items/overview/WorkCharts";
import { narrowsTool } from "@/areas/context/items/work-pages";
import { PracticeReviewsOffNote } from "@/areas/organizations/membership/onboarding/PracticeReviewsOffNote";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { buttonVariants } from "@/components/ui/button";
import { isAvailableReference } from "@/domain/items/item-reference";
import { listLevel } from "@/domain/items/levels/level-kinds";
import { WorkLevelLink } from "@/domain/items/levels/WorkLevelLink";
import { entryLabel, PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { settingsLink } from "@/domain/navigation/settings-pages";
import { useWorkspaceTools } from "@/domain/workspaces/workspace-tools";
import { useNow } from "@/lib/hooks/use-now";
import { combineReadFailures } from "@/lib/panel-state";

import { ToolWork, toolPageOf } from "./-ToolWork";
import { useWorkConnections } from "./-use-work-connections";
import { useWorkFrame, type WorkFrameOf } from "./-use-work-frame";
import { type WorkLevelActions, WorkLevels } from "./-WorkLevels";
import { useWorkTablePart } from "./-WorkTablePart";
import { YourAttention } from "./-YourAttention";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

const HEADING_ID = "your-work-heading";

/** What the reader did, and what waits for them. */
export function YourActivity(levels: WorkLevelActions) {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const frame = useWorkFrame({ title: PAGE_LABELS.activity, headingId: HEADING_ID });
	const stackControls = useDetailStack();
	const tool = toolPageOf(search.tool);
	return (
		<>
			{tool === undefined ? (
				<OwnWork workspaceSlug={workspaceSlug} frame={frame} />
			) : (
				<ToolWork tool={tool} workspaceSlug={workspaceSlug} search={search} frame={frame} />
			)}
			<WorkLevels
				{...levels}
				workspaceSlug={workspaceSlug}
				stack={workStack(search.detail)}
				onClose={stackControls.close}
				removedFocusId={HEADING_ID}
				pageLabel={entryLabel("activity")}
				period={periodFromSearch(search)}
			/>
		</>
	);
}

/** The reader's work in the tools that share one list. */
function OwnWork({ workspaceSlug, frame }: { workspaceSlug: string; frame: WorkFrameOf }) {
	const search = Route.useSearch();
	const { workspaces } = useActiveWorkspaceSlug();
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	const sources = sourcesOfTools(workspace, search.tool);
	const details = useQuery(getWorkspaceOptions({ path: { workspaceSlug } }));
	const hasAccount = details.data && hasCodeAccount(details.data, sources.code);
	// From the reader's own membership, so this page makes no admin read: one would ask for a passkey.
	const { isAdmin } = useWorkspaceAccess();

	if (hasAccount === false && sources.other.length === 0) {
		const hasCode = workspace?.activitySources.some((site) => isAvailableReference(site)) === true;
		return frame({ list: <NoCodeAccount settingsLink={hasCode ? ACCOUNT_LINK : undefined} /> });
	}
	return (
		<OwnWorkParts
			workspaceSlug={workspaceSlug}
			frame={frame}
			notice={
				isAdmin && workspace?.practicesEnabled === false ? (
					<PracticeReviewsOffNote
						workspaceName={workspace.displayName}
						settingsLink={<Link to="/w/$workspaceSlug/admin/settings" params={{ workspaceSlug }} />}
					/>
				) : undefined
			}
		/>
	);
}

/** What waits for the reader, the reader's charts and the reader's work. They read only with an account. */
function OwnWorkParts({
	workspaceSlug,
	frame,
	notice,
}: {
	workspaceSlug: string;
	frame: WorkFrameOf;
	notice: ReactNode;
}) {
	const search = Route.useSearch();
	const { list, listFailed } = useWorkTablePart(workspaceSlug);
	return frame({
		notice,
		insights: !listFailed && (
			<>
				<YourAttention workspaceSlug={workspaceSlug} />
				{/* The charts count all your work, not that of a chosen part of a tool. */}
				{!narrowsTool(search) && <OwnCharts workspaceSlug={workspaceSlug} />}
			</>
		),
		list,
	});
}

const ACCOUNT_LINK = (
	<Link
		{...settingsLink("account", "connected-accounts")}
		className={buttonVariants({ variant: "outline" })}
	>
		Connect an account
	</Link>
);

/** Whether the reader has an account in one of these sources of code. */
function hasCodeAccount(workspace: Workspace, code: readonly string[]) {
	return code.length === 0
		? workspace.hasScmIdentity
		: code.some((source) => workspace.ownActivitySources.includes(source));
}

function OwnCharts({ workspaceSlug }: { workspaceSlug: string }) {
	const charts = useOwnCharts(workspaceSlug);
	return (
		<WorkCharts {...charts} listLink={(query) => <WorkLevelLink level={listLevel(query)} />} />
	);
}

/**
 * The reads of the reader's own counts: the period of each tool, for the cards, and the last year
 * of each type of work, for the calendars.
 */
function useOwnCharts(workspaceSlug: string) {
	const search = Route.useSearch();
	const period = periodFromSearch(search);
	const { tools } = useWorkspaceTools();
	const types = countedTypes(tools, search.tool);
	const today = new Date(useNow());
	const connections = useWorkConnections(workspaceSlug) ?? [];
	const counts = usePeriodCounts(workspaceSlug, types, periodUtcDays(period, today), {
		own: true,
		connections,
	});
	const [open, onOpenChange] = useState(false);
	const years = useYears(workspaceSlug, open ? types : [], { own: true, today });
	return {
		overview: overviewFromReads({
			period: { label: periodLabel(period), previous: previousPeriodLabel(period) },
			counts: counts.counts,
			tools,
			years: years.years,
		}),
		charts: counts.counts && allCharts({ open, onOpenChange }, years.reads),
		failure: combineReadFailures([...counts.reads, ...years.reads]),
	};
}

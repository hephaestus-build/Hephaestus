import { getRouteApi } from "@tanstack/react-router";

import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { entryLabel, PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { periodFromSearch } from "@/modules/context/queries/activity/activity-period";
import { workStack } from "@/modules/context/queries/activity/activity-search";

import { OwnWork } from "./-OwnWork";
import { ToolWork, toolPageOf } from "./-ToolWork";
import { useWorkFrame } from "./-use-work-frame";
import { type WorkLevelActions, WorkLevels } from "./-WorkLevels";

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

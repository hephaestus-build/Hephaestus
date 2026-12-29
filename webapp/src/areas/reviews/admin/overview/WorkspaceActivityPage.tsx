import type { ReactElement } from "react";

import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";

import {
	WorkspaceActivityTimeline,
	type WorkspaceActivityTimelineProps,
} from "./WorkspaceActivityTimeline";

/** What the cards of the Overview open: every measure on one axis, each with all its parts. */
export function WorkspaceActivityPage({
	overviewLink,
	...timeline
}: WorkspaceActivityTimelineProps & { overviewLink: ReactElement }) {
	return (
		<PageLayout>
			<PageHeader
				back={<PageBackLink render={overviewLink}>Back to Overview</PageBackLink>}
				title="Activity"
			/>
			<WorkspaceActivityTimeline {...timeline} />
		</PageLayout>
	);
}

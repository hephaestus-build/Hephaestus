import { createFileRoute } from "@tanstack/react-router";

import { LearningBack, memberEntryLink } from "@/modules/learning/entry/entry-links";
import { useLearningEntry } from "@/modules/learning/entry/use-learning-entry";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { LearningActivityPage } from "./LearningActivityPage";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/learning/activities/$key")({
	remountDeps: ({ params }) => params,
	head: pageHead("Activity"),
	component: LearningActivityPageRoute,
});

function LearningActivityPageRoute() {
	const { workspaceSlug, key } = Route.useParams();
	const state = useLearningEntry(workspaceSlug, key, "ACTIVITY");
	return (
		<LearningActivityPage
			back={<LearningBack workspaceSlug={workspaceSlug} kind="ACTIVITY" />}
			state={state}
			entryLink={memberEntryLink(workspaceSlug)}
		/>
	);
}

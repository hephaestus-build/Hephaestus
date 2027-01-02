import { createFileRoute } from "@tanstack/react-router";

import { WorkLink } from "@/domain/items/WorkLink";
import { LearningBack, memberEntryLink } from "@/modules/learning/entry/entry-links";
import { useLearningEntry } from "@/modules/learning/entry/use-learning-entry";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { LearningResourcePage } from "./LearningResourcePage";
import { placeHash } from "./work-place";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/learning/resources/$key")({
	remountDeps: ({ params }) => params,
	head: pageHead("Learning resource"),
	component: LearningResourcePageRoute,
});

function LearningResourcePageRoute() {
	const { workspaceSlug, key } = Route.useParams();
	const state = useLearningEntry(workspaceSlug, key, "RESOURCE");
	return (
		<LearningResourcePage
			back={<LearningBack workspaceSlug={workspaceSlug} kind="RESOURCE" />}
			state={state}
			entryLink={memberEntryLink(workspaceSlug)}
			placeLink={(place) => (
				<WorkLink workspaceSlug={workspaceSlug} itemId={place.itemId} hash={placeHash(place)} />
			)}
		/>
	);
}

import { createFileRoute } from "@tanstack/react-router";

import { LearningBack, memberEntryLink } from "@/modules/learning/entry/entry-links";
import { useLearningEntry } from "@/modules/learning/entry/use-learning-entry";
import { useOutcomeFocus } from "@/modules/plans/goals/use-outcome-focus";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { FocusButton } from "./FocusButton";
import { LearningOutcomePage } from "./LearningOutcomePage";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/learning/outcomes/$key")({
	remountDeps: ({ params }) => params,
	head: pageHead("Learning outcome"),
	component: LearningOutcomePageRoute,
});

function LearningOutcomePageRoute() {
	const { workspaceSlug, key } = Route.useParams();
	const state = useLearningEntry(workspaceSlug, key, "OUTCOME");
	const { inFocus, isKnown, pending, onToggle } = useOutcomeFocus(workspaceSlug);
	const isInFocus = inFocus.has(key);
	// An archived outcome takes no new goal. One that is in focus can still leave it.
	const entry = state.status === "ready" ? state.entry : undefined;
	const canChange = isKnown && (isInFocus || entry?.state === "ACTIVE");
	return (
		<LearningOutcomePage
			back={<LearningBack workspaceSlug={workspaceSlug} kind="OUTCOME" />}
			state={state}
			entryLink={memberEntryLink(workspaceSlug)}
			focus={
				canChange ? (
					<FocusButton inFocus={isInFocus} pending={pending} onToggle={() => onToggle(key)} />
				) : undefined
			}
		/>
	);
}

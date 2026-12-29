import { createFileRoute, Link } from "@tanstack/react-router";
import { useState } from "react";

import { ReviewResultRow } from "@/areas/reviews/profile/ReviewResultRow";
import { workspaceReturnTo } from "@/areas/workspaces/lib/workspace-return-to";
import { feedbackExample } from "@/areas/workspaces/onboarding/feedback-example";
import { FeedbackExamplePage } from "@/areas/workspaces/onboarding/FeedbackExamplePage";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { pageHead } from "@/lib/page-title";
import { useWorkOptions } from "@/lib/work-options";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/example")({
	head: pageHead("Example feedback"),
	validateSearch: (search): { view?: "evidence" | "revision"; returnTo?: string } => ({
		view: search.view === "evidence" || search.view === "revision" ? search.view : undefined,
		returnTo: typeof search.returnTo === "string" ? search.returnTo : undefined,
	}),
	component: ExampleRoute,
});

/**
 * The example a new member opens from Get started. It reads nothing from the server and writes
 * nothing to it: the example is the onboarding module's own made-up data, so no query of the reader's
 * feedback runs here, and reading that feed would deliver it.
 */
function ExampleRoute() {
	const { workspaceSlug } = Route.useParams();
	const { view, returnTo } = Route.useSearch();
	// Only the time is fixed at mount. The provider follows the workspace, because a move to another
	// workspace keeps this route mounted.
	const [openedAt] = useState(() => new Date());
	const { workspaces } = useActiveWorkspaceSlug();
	const workspace = workspaces.find((entry) => entry.workspaceSlug === workspaceSlug);
	const example = feedbackExample(openedAt, useWorkOptions(), workspace?.sites);
	const shown = view ?? "card";

	return (
		<FeedbackExamplePage
			example={example}
			view={shown}
			viewLink={(step) => (
				<Link
					to="/w/$workspaceSlug/example"
					params={{ workspaceSlug }}
					search={{ view: step === "card" ? undefined : step, returnTo }}
				/>
			)}
			leaveLink={<Link to="." href={workspaceReturnTo(returnTo, workspaceSlug, "example")} />}
			renderObservation={(result) => <ReviewResultRow result={result} defaultOpen />}
		/>
	);
}

import { createFileRoute, Link } from "@tanstack/react-router";
import { useEffect, useState } from "react";

import { ReviewResultRow } from "@/areas/reviews/profile/ReviewResultRow";
import { workspaceReturnTo } from "@/areas/workspaces/lib/workspace-return-to";
import { feedbackExample } from "@/areas/workspaces/onboarding/feedback-example";
import { FeedbackExamplePage } from "@/areas/workspaces/onboarding/FeedbackExamplePage";
import { writeExampleFollowed } from "@/areas/workspaces/onboarding/get-started-record";
import { pageHead } from "@/lib/page-title";
import { useWorkProvider } from "@/lib/work-provider-context";
import { useAuth } from "@/runtime/auth/AuthContext";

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
	const example = feedbackExample(openedAt, useWorkProvider());
	const shown = view ?? "card";
	const accountId = useAuth().getUserId();
	// Reaching the revised work is following the example to its end: Get started marks it Done.
	useEffect(() => {
		if (shown === "revision" && accountId !== undefined) {
			writeExampleFollowed(accountId);
		}
	}, [shown, accountId]);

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

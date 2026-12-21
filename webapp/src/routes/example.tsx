import { createFileRoute, Link } from "@tanstack/react-router";
import { useState } from "react";

import { ReviewResultRow } from "@/areas/reviews/profile/ReviewResultRow";
import { feedbackExample } from "@/areas/workspaces/onboarding/feedback-example";
import { FeedbackExamplePage } from "@/areas/workspaces/onboarding/FeedbackExamplePage";
import { pageHead } from "@/lib/page-title";

export const Route = createFileRoute("/example")({
	head: pageHead("Example of feedback"),
	validateSearch: (search): { view?: "evidence" | "revision" } => ({
		view: search.view === "evidence" || search.view === "revision" ? search.view : undefined,
	}),
	component: PublicExampleRoute,
});

function PublicExampleRoute() {
	const { view } = Route.useSearch();
	const [example] = useState(() => feedbackExample(new Date()));
	return (
		<FeedbackExamplePage
			example={example}
			view={view ?? "card"}
			viewLink={(step) => (
				<Link to="/example" search={{ view: step === "card" ? undefined : step }} />
			)}
			leaveLink={<Link to="/" preload={false} />}
			renderObservation={(result) => <ReviewResultRow result={result} defaultOpen />}
		/>
	);
}

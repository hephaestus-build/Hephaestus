import { createFileRoute, stripSearchParams } from "@tanstack/react-router";
import { z } from "zod";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import {
	DEFAULT_FEEDBACK_TAB,
	feedbackSearch,
} from "@/modules/mentoring/conversations/feedback/feedback-search";
import { FeedbackPage } from "@/modules/mentoring/conversations/feedback/FeedbackPage";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";

import { useOwnFeedback } from "./-use-own-feedback";

const feedbackPageSearch = z.object(feedbackSearch);

/** The person's own feedback, as a tab of Mentoring. */
export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/feedback/")({
	component: YourFeedback,
	remountDeps: ({ params }) => params.workspaceSlug,
	validateSearch: feedbackPageSearch,
	search: {
		middlewares: [
			stripSearchParams<z.infer<typeof feedbackPageSearch>>({ feedback: DEFAULT_FEEDBACK_TAB }),
		],
	},
	head: pageHead(PAGE_LABELS["your-feedback"]),
});

function YourFeedback() {
	const { workspaceSlug } = Route.useParams();
	const { feedback: tab } = Route.useSearch();
	const navigate = Route.useNavigate();
	const page = useOwnFeedback({
		workspaceSlug,
		returnTo: `/w/${workspaceSlug}/feedback`,
		tab,
		onTabChange: (feedback) => {
			void navigate({ search: { feedback }, replace: true, resetScroll: false });
		},
		onOpenPractice: (key) => {
			void navigate({
				to: "/w/$workspaceSlug/learning/resources/$key",
				params: { workspaceSlug, key },
			});
		},
	});
	return <FeedbackPage {...page} />;
}

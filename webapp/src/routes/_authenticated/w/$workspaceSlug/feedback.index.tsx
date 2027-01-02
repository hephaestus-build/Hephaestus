import { createFileRoute, stripSearchParams } from "@tanstack/react-router";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";

import {
	PRACTICES_SEARCH_DEFAULTS,
	type PracticesSearch,
	practicesSearchSchema,
} from "./-practices-search";
import { OwnPracticeRecord } from "./-YourPractices";

/**
 * The person's own feedback, as a tab of Mentoring. It reads the search of Practices, because a card
 * opens the same levels here as there.
 */
export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/feedback/")({
	component: YourFeedback,
	remountDeps: ({ params }) => params.workspaceSlug,
	validateSearch: practicesSearchSchema,
	search: {
		middlewares: [stripSearchParams<PracticesSearch>(PRACTICES_SEARCH_DEFAULTS)],
	},
	head: pageHead(PAGE_LABELS["your-feedback"]),
});

function YourFeedback() {
	const { workspaceSlug } = Route.useParams();
	return (
		<OwnPracticeRecord page="feedback" workspaceSlug={workspaceSlug} search={Route.useSearch()} />
	);
}

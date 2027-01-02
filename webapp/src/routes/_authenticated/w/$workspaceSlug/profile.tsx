import { createFileRoute, stripSearchParams } from "@tanstack/react-router";
import { z } from "zod";

import { detailStackSchema } from "@/components/patterns/details/drawer/detail-stack";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import {
	DEFAULT_FEEDBACK_TAB,
	feedbackSearch,
} from "@/modules/mentoring/conversations/feedback/feedback-search";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";

import { PROFILE_LEVEL_KINDS } from "@/modules/mentoring/sessions/profile-address";
import { Profile } from "./-Profile";

const profileSearchSchema = z.object({
	feedback: feedbackSearch.feedback,
	...detailStackSchema(PROFILE_LEVEL_KINDS).shape,
});

/** The person's own page about their learning. Only they can open it. */
export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/profile")({
	component: ProfileRoute,
	remountDeps: ({ params }) => params.workspaceSlug,
	validateSearch: profileSearchSchema,
	search: {
		middlewares: [
			stripSearchParams<z.infer<typeof profileSearchSchema>>({ feedback: DEFAULT_FEEDBACK_TAB }),
		],
	},
	head: pageHead(PAGE_LABELS.profile),
});

function ProfileRoute() {
	const { workspaceSlug } = Route.useParams();
	const { feedback, detail } = Route.useSearch();
	return <Profile workspaceSlug={workspaceSlug} tab={feedback} detail={detail} />;
}

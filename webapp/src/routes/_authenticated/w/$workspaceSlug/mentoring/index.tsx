import { createFileRoute, lazyRouteComponent } from "@tanstack/react-router";
import { z } from "zod";

import { practiceReviewsSearchSchema } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { feedbackSearchSchema } from "@/areas/reviews/admin/practice-reviews/review-search";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { workspaceAdminHead } from "@/lib/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/mentoring/")({
	head: workspaceAdminHead(PAGE_LABELS["sent-feedback"]),
	validateSearch: z.intersection(
		feedbackSearchSchema,
		practiceReviewsSearchSchema.extend({
			failed: z.literal(true).optional().catch(undefined),
			commentFrom: z.iso.date().optional().catch(undefined),
			commentTo: z.iso.date().optional().catch(undefined),
		}),
	),
	remountDeps: ({ params }) => params.workspaceSlug,
	component: lazyRouteComponent(async () => import("./-FeedbackRoute"), "FeedbackRoute"),
});

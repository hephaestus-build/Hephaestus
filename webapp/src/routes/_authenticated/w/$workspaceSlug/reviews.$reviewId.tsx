import { createFileRoute, notFound } from "@tanstack/react-router";
import { z } from "zod";

import type { ReviewPlace } from "@/areas/reviews/runs/live-review/review-place";

import { resolveWorkspaceMembership } from "@/app/access/workspace-gate";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { useSearchPatch } from "@/lib/search-params";
import { hasMinimumWorkspaceRole } from "@/modules/organizations/workspaces/shared/workspace-roles";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { ReviewDetailContent } from "./-review-detail";
import { reviewPageSearch } from "./-review-search";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/reviews/$reviewId")({
	head: pageHead("Review"),
	validateSearch: reviewPageSearch,
	beforeLoad: async ({ params, search, context }) => {
		if (!z.guid().safeParse(params.reviewId).success) {
			throw notFound();
		}
		if (search.view === "workspace") {
			const membership = await resolveWorkspaceMembership(
				context.queryClient,
				params.workspaceSlug,
			);
			if (!hasMinimumWorkspaceRole(membership?.role, "ADMIN")) {
				throw notFound();
			}
		}
	},
	component: ReviewPage,
});

function ReviewPage() {
	const { workspaceSlug, reviewId } = Route.useParams();
	const { view, step } = Route.useSearch();
	const setPlace = useSearchPatch<ReviewPlace>();
	const workspacePath = `/w/${encodeURIComponent(workspaceSlug)}`;
	const parent =
		view === "workspace"
			? { path: `${workspacePath}/admin/practices/reviews`, name: "Reviews" }
			: { path: `${workspacePath}/my-reviews`, name: "My reviews" };
	return (
		<PageLayout>
			<PageHeader title="Review" back={<PageBack parent={parent} />} />
			<ReviewDetailContent
				workspaceSlug={workspaceSlug}
				reviewId={reviewId}
				view={view}
				place={{ step }}
				onPlaceChange={setPlace}
			/>
		</PageLayout>
	);
}

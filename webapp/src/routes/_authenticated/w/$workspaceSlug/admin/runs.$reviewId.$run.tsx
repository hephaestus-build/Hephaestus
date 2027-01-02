import { createFileRoute } from "@tanstack/react-router";
import { reviewPlaceSearch, type ReviewPlace } from "@/areas/reviews/runs/live-review/review-place";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { entryLabel } from "@/domain/navigation/navigation-labels";
import { useSearchPatch } from "@/lib/search-params";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { LiveReviewContent } from "@/routes/_authenticated/w/$workspaceSlug/-LiveReviewContent";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/runs/$reviewId/$run")({
	head: workspaceAdminHead("Run"),
	validateSearch: reviewPlaceSearch,
	remountDeps: ({ params }) => params,
	component: RunRoute,
});

function RunRoute() {
	const { workspaceSlug, reviewId, run } = Route.useParams();
	const place = Route.useSearch();
	const setPlace = useSearchPatch<ReviewPlace>();
	return (
		<PageLayout>
			<PageHeader
				title="Run"
				back={
					<PageBack
						parent={{
							path: `/w/${encodeURIComponent(workspaceSlug)}/admin/runs`,
							name: entryLabel("runs"),
						}}
					/>
				}
			/>
			<LiveReviewContent
				workspaceSlug={workspaceSlug}
				reviewId={reviewId}
				own={false}
				run={run}
				place={place}
				onPlaceChange={setPlace}
				fallback={<p>This run is unavailable.</p>}
			/>
		</PageLayout>
	);
}

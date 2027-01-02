import { createFileRoute } from "@tanstack/react-router";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { LiveReviewContent } from "./-LiveReviewContent";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/my-reviews_/$review/runs/$run",
)({
	head: pageHead("Run"),
	remountDeps: ({ params }) => params,
	component: MyRun,
});
function MyRun() {
	const { workspaceSlug, review, run } = Route.useParams();
	return (
		<PageLayout>
			<PageHeader
				title="Run"
				back={
					<PageBack
						parent={{
							path: `/w/${encodeURIComponent(workspaceSlug)}/my-reviews`,
							name: "My reviews",
						}}
					/>
				}
			/>
			<LiveReviewContent
				workspaceSlug={workspaceSlug}
				reviewId={review}
				own
				run={run}
				fallback={<p role="alert">This run is unavailable.</p>}
			/>
		</PageLayout>
	);
}

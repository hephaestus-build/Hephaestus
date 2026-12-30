import { createFileRoute } from "@tanstack/react-router";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { pageHead } from "@/lib/page-title";
import { RunReview } from "./-RunReview";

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
		<PageLayout width="reading">
			<RunReview
				workspaceSlug={workspaceSlug}
				reviewId={review}
				own
				requestedRun={run}
				fallback={<p role="alert">This run is unavailable.</p>}
			/>
		</PageLayout>
	);
}

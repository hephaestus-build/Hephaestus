import { createFileRoute } from "@tanstack/react-router";
import { requireReviewAdmin } from "./-review-admin-access";

import { reportSearchSchema } from "@/areas/reviews/admin/practice-reviews/report/report-search";
import { ReviewReportPage } from "@/areas/reviews/admin/practice-reviews/report/ReviewReportPage";
import { useReviewReport } from "@/areas/reviews/hooks/use-review-report";
import { workspaceAdminHead } from "@/lib/page-title";
import { useSearchPatch } from "@/lib/search-params";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/reviews/$reviewId_/report")({
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	beforeLoad: async ({ context, params }) => requireReviewAdmin(context, params.workspaceSlug),
	validateSearch: reportSearchSchema,
	head: workspaceAdminHead("Review report"),
	component: ReviewReportRoute,
});

function ReviewReportRoute() {
	const { workspaceSlug, reviewId } = Route.useParams();
	const { tab = "problems", baseline, fileStatus } = Route.useSearch();
	const patch = useSearchPatch<{
		tab?: string;
		baseline?: string;
		fileStatus?: string;
	}>();
	const report = useReviewReport(workspaceSlug, reviewId, { baseline, fileStatus });
	return (
		<ReviewReportPage
			workspaceSlug={workspaceSlug}
			reviewId={reviewId}
			{...report}
			tab={tab}
			onTabChange={(next) => patch({ tab: next === "problems" ? undefined : next })}
			problemFilter={baseline}
			onProblemFilterChange={(next) => patch({ baseline: next })}
			fileFilter={fileStatus}
			onFileFilterChange={(next) => patch({ fileStatus: next })}
		/>
	);
}

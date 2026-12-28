import type { reportSearchSchema } from "@/areas/reviews/admin/practice-reviews/report/report-search";
import { ReviewReportPage } from "@/areas/reviews/admin/practice-reviews/report/ReviewReportPage";
import { useReviewReport } from "@/areas/reviews/hooks/use-review-report";
import { useSearchPatch } from "@/lib/search-params";

export function RepositoryReviewReport({
	workspaceSlug,
	reviewId,
	search,
}: {
	workspaceSlug: string;
	reviewId: string;
	search: ReturnType<typeof reportSearchSchema.parse>;
}) {
	const { tab = "problems", baseline, fileStatus } = search;
	const patch = useSearchPatch<{
		tab?: string;
		baseline?: string;
		fileStatus?: string;
	}>();
	const report = useReviewReport(workspaceSlug, reviewId, { baseline, fileStatus });
	return (
		<ReviewReportPage
			embedded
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

import { createFileRoute } from "@tanstack/react-router";
import { pageTitle } from "@/lib/page-title";
import { PracticeAnalysis } from "./-PracticeAnalysis";
import { practiceAnalysisSearch } from "./-practices-search";
import { requirePracticeAdmin } from "./-require-practice-admin";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/practices_/results")({
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	beforeLoad: requirePracticeAdmin,
	validateSearch: practiceAnalysisSearch,
	head: () => ({ meta: [{ title: pageTitle("Results by practice") }] }),
	component: Page,
});
function Page() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	return <PracticeAnalysis workspaceSlug={workspaceSlug} search={search} page="results" />;
}

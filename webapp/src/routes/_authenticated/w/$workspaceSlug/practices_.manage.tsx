import { createFileRoute } from "@tanstack/react-router";
import { requirePracticeAdmin } from "./-require-practice-admin";

import { pageTitle } from "@/lib/page-title";
import { practicesSearchSchema } from "./-practices-search";
import { PracticeCollection } from "./-WorkspacePractices";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/practices_/manage")({
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	validateSearch: practicesSearchSchema,
	beforeLoad: requirePracticeAdmin,
	head: () => ({ meta: [{ title: pageTitle("Manage practices") }] }),
	component: ManagePractices,
});

function ManagePractices() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	return (
		<PracticeCollection
			key={workspaceSlug}
			workspaceSlug={workspaceSlug}
			search={search}
			canReadOwn={false}
			editing
		/>
	);
}

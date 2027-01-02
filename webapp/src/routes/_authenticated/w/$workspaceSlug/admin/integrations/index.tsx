import { createFileRoute } from "@tanstack/react-router";
import { useId } from "react";
import { z } from "zod";

import { WorkspaceFailedEventsNotice } from "@/areas/context/connections/admin/integrations/WorkspaceFailedEventsNotice";
import { useFailedEventsCheck } from "@/areas/context/connections/hooks/use-failed-events-check";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";

import { Integrations } from "./-Integrations";
import { integrationsSearch } from "./-integrations-search";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/integrations/")({
	head: workspaceAdminHead(PAGE_LABELS.integrations),
	validateSearch: z.object(integrationsSearch),
	// A route's loader is in the entry, so the code that reads the draft loads with the form.
	loader: async (options) => {
		const { credentialLoader } = await import("@/modules/accounts/signin/credential-loader");
		return credentialLoader(options);
	},
	// A level consumes the draft. A cached answer would bring it back on a later visit.
	gcTime: 0,
	// The same tool can appear in another workspace, so a switch must not keep a level's requests.
	remountDeps: ({ params }) => params.workspaceSlug,
	component: IntegrationsPage,
});

function IntegrationsPage() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const draft = Route.useLoaderData();
	const headingId = useId();
	const { hasFailedEvents, failure } = useFailedEventsCheck(workspaceSlug);
	const checkRetryRef = useFocusOnLeave(headingId);
	return (
		<PageLayout>
			<PageHeader title={PAGE_LABELS.integrations} headingId={headingId} />
			{hasFailedEvents && <WorkspaceFailedEventsNotice workspaceSlug={workspaceSlug} />}
			{failure !== undefined && (
				<QueryErrorAlert
					title="Couldn’t check for failed events"
					retryRef={checkRetryRef}
					{...failure}
				/>
			)}
			<Integrations
				workspaceSlug={workspaceSlug}
				search={search}
				draft={draft}
				headingId={headingId}
			/>
		</PageLayout>
	);
}

import { createFileRoute } from "@tanstack/react-router";
import { z } from "zod";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { AccountRef } from "@/domain/items/AccountRef";
import { ProviderLink } from "@/domain/items/ProviderLink";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { PersonDataContainer } from "@/modules/accounts/privacy/PersonDataContainer";
import { organizationAdminHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/admin/person-data")({
	head: organizationAdminHead(PAGE_LABELS["person-data"]),
	validateSearch: z.object({ requestId: z.uuid().optional().catch(undefined) }),
	component: PersonDataRoute,
});

function PersonDataRoute() {
	const { requestId } = Route.useSearch();
	const navigate = Route.useNavigate();
	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["person-data"]}
				description="Answer access and erasure requests across every workspace."
			/>
			<PersonDataContainer
				AccountRef={AccountRef}
				ProviderLink={ProviderLink}
				requestId={requestId}
				onRequestOpen={(id) => {
					void navigate({ search: { requestId: id }, resetScroll: false });
				}}
			/>
		</PageLayout>
	);
}

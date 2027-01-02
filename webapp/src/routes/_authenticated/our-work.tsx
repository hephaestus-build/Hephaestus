import { createFileRoute, retainSearchParams } from "@tanstack/react-router";

import { ProfileSettingsContainer } from "@/areas/profile/preferences/ProfileSettingsContainer";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import type { Route as RootRoute } from "@/routes/__root";

export const Route = createFileRoute("/_authenticated/our-work")({
	search: {
		middlewares: [retainSearchParams<typeof RootRoute.types.fullSearchSchema>(["chromeWorkspace"])],
	},
	head: pageHead(PAGE_LABELS["personal-goal"]),
	component: GoalsPage,
});

function GoalsPage() {
	return (
		<PageLayout>
			<PageHeader title="Goals and preferences" />
			<ProfileSettingsContainer />
		</PageLayout>
	);
}

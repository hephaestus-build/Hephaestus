import { createFileRoute, retainSearchParams, useParams } from "@tanstack/react-router";

import { settingsViewOf } from "@/lib/commands/settings-pages";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { pageHead } from "@/lib/page-title";
import SettingsContainer from "@/routes/-settings/SettingsContainer";
import type { Route as RootRoute } from "@/routes/__root";

/** The settings on their own, from a shared link, an email or a comment. In the app they open over a page. */
export const Route = createFileRoute("/_authenticated/settings")({
	search: {
		middlewares: [retainSearchParams<typeof RootRoute.types.fullSearchSchema>(["chromeWorkspace"])],
	},
	head: pageHead(PAGE_LABELS["user-settings"]),
	component: SettingsPage,
});

/** One dialog for the list and each section, so it stays open from one to the next. */
function SettingsPage() {
	const { section } = useParams({ strict: false });
	return <SettingsContainer view={settingsViewOf(section) ?? "menu"} standalone />;
}

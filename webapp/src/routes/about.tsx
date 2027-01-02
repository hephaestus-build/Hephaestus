import { createFileRoute } from "@tanstack/react-router";
import { queryLoadState } from "@/lib/panel-state";

import environment from "@/environment";
import { useContributors } from "@/modules/operations/contributors/use-contributors";
import { usePublicUsagePublished } from "@/modules/operations/installation/use-public-usage-published";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { AboutPage } from "@/site/about/AboutPage";
import { TEAM } from "@/site/about/team";
import { useSiteReader } from "@/site/hooks/use-site-reader";

export const Route = createFileRoute("/about")({
	head: pageHead("About"),
	component: AboutContainer,
});

function AboutContainer() {
	const reader = useSiteReader();
	const query = useContributors();
	const contributors = (query.data ?? []).filter(
		({ id, login }) => !isBot(login) && TEAM.every((member) => member.id !== id),
	);

	return (
		<AboutPage
			reader={reader}
			build={environment.build}
			environmentName={environment.deployment.nameBesideProduction}
			showPublicUsage={usePublicUsagePublished()}
			people={{ team: TEAM, contributors, contributorsState: queryLoadState(query) }}
		/>
	);
}

/** GitHub marks most bots in their login. Copilot commits under an account without the mark. */
function isBot(login: string): boolean {
	return login.endsWith("[bot]") || login.toLowerCase() === "copilot";
}

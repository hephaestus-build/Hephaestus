import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { queryLoadState } from "@/lib/panel-state";

import { listGlobalContributorsOptions } from "@/api/@tanstack/react-query.gen";
import { usePublicUsagePublished } from "@/areas/operations/hooks/use-public-usage-published";
import { AboutPage } from "@/areas/operations/installation/site/about/AboutPage";
import { TEAM } from "@/areas/operations/installation/site/about/team";
import { useSiteReader } from "@/areas/operations/installation/site/hooks/use-site-reader";
import environment from "@/environment";
import { pageHead } from "@/lib/page-title";

export const Route = createFileRoute("/about")({
	head: pageHead("About"),
	component: AboutContainer,
});

function AboutContainer() {
	const reader = useSiteReader();
	const query = useQuery({
		...listGlobalContributorsOptions(),
		gcTime: Number.POSITIVE_INFINITY,
	});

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

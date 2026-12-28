import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { queryLoadState } from "@/lib/panel-state";

import { listGlobalContributorsOptions } from "@/api/@tanstack/react-query.gen";
import { usePublicUsagePublished } from "@/areas/operations/hooks/use-public-usage-published";
import { AboutPage } from "@/areas/site/about/AboutPage";
import { PROJECT_LEAD } from "@/areas/site/about/project-lead";
import { HOME_BACK_PARENT, PageBack } from "@/components/patterns/details/PageBack";
import environment from "@/environment";
import { pageHead } from "@/lib/page-title";

export const Route = createFileRoute("/about")({
	head: pageHead("About"),
	component: AboutContainer,
});

function AboutContainer() {
	const showPublicUsage = usePublicUsagePublished();
	const query = useQuery({
		...listGlobalContributorsOptions(),
		gcTime: Number.POSITIVE_INFINITY,
	});

	// Filter out the project manager and bots
	const people = (query.data ?? []).filter(
		(contributor) => contributor.id !== PROJECT_LEAD.id && !contributor.login.includes("[bot]"),
	);

	return (
		<AboutPage
			back={<PageBack parent={HOME_BACK_PARENT} />}
			server={{
				environmentName: environment.deployment.name,
				build: environment.build,
				showPublicUsage,
			}}
			projectManager={PROJECT_LEAD}
			contributors={{ people, state: queryLoadState(query) }}
		/>
	);
}

import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import { listGlobalContributorsOptions } from "@/api/@tanstack/react-query.gen";
import { HOME_BACK_PARENT, PageBack } from "@/components/layout/PageBack";
import { AboutPage } from "@/components/site/about/AboutPage";
import { PROJECT_LEAD } from "@/components/site/about/project-lead";
import { pageHead } from "@/lib/page-title";

export const Route = createFileRoute("/about")({
	head: pageHead("About"),
	component: AboutContainer,
});

function AboutContainer() {
	const {
		data: contributors = [],
		isPending,
		isError,
	} = useQuery({
		...listGlobalContributorsOptions(),
		gcTime: Number.POSITIVE_INFINITY,
	});

	// Filter out the project manager and bots
	const otherContributors = contributors.filter(
		(contributor) => contributor.id !== PROJECT_LEAD.id && !contributor.login.includes("[bot]"),
	);

	return (
		<AboutPage
			back={<PageBack parent={HOME_BACK_PARENT} />}
			projectManager={PROJECT_LEAD}
			loading={isPending}
			isError={isError}
			otherContributors={otherContributors}
		/>
	);
}

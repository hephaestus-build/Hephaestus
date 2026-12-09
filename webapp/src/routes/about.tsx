import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import { listGlobalContributorsOptions } from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import { HOME_BACK_PARENT, PageBack } from "@/components/layout/PageBack";
import { AboutPage } from "@/components/site/about/AboutPage";
import type { ProjectManager } from "@/components/site/about/ProjectManagerCard";
import { pageHead } from "@/lib/page-title";

export const Route = createFileRoute("/about")({
	head: pageHead("About"),
	component: AboutContainer,
});

const PROJECT_MANAGER_DATA: ProjectManager = {
	id: 5_898_705,
	login: "felixtjdietrich",
	name: "Felix T.J. Dietrich",
	title: "Project lead",
	description:
		"Felix started Hephaestus as part of his doctoral research at TUM and leads the open-source project. His research studies how feedback on day-to-day software work can support developer learning.",
	avatarUrl: "https://avatars.githubusercontent.com/u/5898705",
	htmlUrl: "https://github.com/felixtjdietrich",
	websiteUrl: "https://aet.cit.tum.de/people/dietrich/",
};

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
		(contributor) =>
			contributor.id !== PROJECT_MANAGER_DATA.id && !contributor.login.includes("[bot]"),
	);

	return (
		<AboutPage
			back={<PageBack parent={HOME_BACK_PARENT} />}
			projectManager={PROJECT_MANAGER_DATA}
			loading={isPending}
			isError={isError}
			otherContributors={otherContributors}
		/>
	);
}

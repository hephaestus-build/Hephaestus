import type { ReactNode } from "react";
import type { ContributorSectionProps } from "./ContributorSection";

import { InfoPage } from "@/areas/site/InfoPage";

import { AboutHeroSection } from "./AboutHeroSection";
import { AboutResearchSection } from "./AboutResearchSection";
import { AboutTeamSection } from "./AboutTeamSection";
import { AboutVersionSection, type AboutVersionSectionProps } from "./AboutVersionSection";
import type { ProjectManager } from "./ProjectManagerCard";

export interface AboutPageProps {
	back?: ReactNode;
	server: AboutVersionSectionProps;
	projectManager: ProjectManager;
	contributors: ContributorSectionProps;
}

export function AboutPage({ back, server, projectManager, contributors }: AboutPageProps) {
	return (
		<InfoPage back={back} title="About Hephaestus">
			<AboutHeroSection />
			<AboutVersionSection {...server} />
			<AboutTeamSection projectManager={projectManager} contributors={contributors} />
			<AboutResearchSection />
		</InfoPage>
	);
}

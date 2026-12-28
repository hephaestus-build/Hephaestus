import type { ReactNode } from "react";
import type { ContributorSectionProps } from "./ContributorSection";

import { PageLayout } from "@/components/patterns/page/PageLayout";

import { AboutCallToActionSection } from "./AboutCallToActionSection";
import { AboutHeroSection } from "./AboutHeroSection";
import { AboutMissionSection } from "./AboutMissionSection";
import { AboutTeamSection } from "./AboutTeamSection";
import type { ProjectManager } from "./ProjectManagerCard";

interface AboutPageProps {
	back?: ReactNode;
	projectManager: ProjectManager;
	contributors: ContributorSectionProps;
}

export function AboutPage({ back, projectManager, contributors }: AboutPageProps) {
	return (
		<PageLayout width="reading">
			<div className="space-y-4">
				{back}
				<AboutHeroSection />
			</div>
			<AboutMissionSection />
			<AboutTeamSection projectManager={projectManager} contributors={contributors} />
			<AboutCallToActionSection />
		</PageLayout>
	);
}

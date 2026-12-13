import type { ReactNode } from "react";

import type { Contributor } from "@/components/common/ContributorGrid";

import { AboutCallToActionSection } from "./AboutCallToActionSection";
import { AboutHeroSection } from "./AboutHeroSection";
import { AboutMissionSection } from "./AboutMissionSection";
import { AboutTeamSection } from "./AboutTeamSection";
import type { ProjectManager } from "./ProjectManagerCard";

interface AboutPageProps {
	back?: ReactNode;
	loading: boolean;
	isError: boolean;
	projectManager: ProjectManager;
	otherContributors: Contributor[];
}

export function AboutPage({
	back,
	loading,
	isError,
	projectManager,
	otherContributors,
}: AboutPageProps) {
	return (
		<div className="mx-auto w-full max-w-3xl space-y-10 py-4 sm:py-8">
			<div>
				{back}
				<AboutHeroSection />
			</div>
			<AboutMissionSection />
			<AboutTeamSection
				projectManager={projectManager}
				contributors={otherContributors}
				isContributorsLoading={loading}
				isContributorsError={isError}
			/>
			<AboutCallToActionSection />
		</div>
	);
}

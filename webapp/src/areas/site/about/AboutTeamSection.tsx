import type { Contributor } from "@/components/common/ContributorGrid";
import { InlineLink } from "@/components/common/InlineLink";

import { ContributorSection } from "./ContributorSection";
import { type ProjectManager, ProjectManagerCard } from "./ProjectManagerCard";

interface AboutTeamSectionProps {
	projectManager: ProjectManager;
	contributors: Contributor[];
	isContributorsLoading: boolean;
	isContributorsError: boolean;
}

export function AboutTeamSection({
	projectManager,
	contributors,
	isContributorsLoading,
	isContributorsError,
}: AboutTeamSectionProps) {
	return (
		<section id="team" aria-labelledby="about-team-heading" className="space-y-5">
			<h2 id="about-team-heading" className="text-2xl font-bold tracking-tight sm:text-3xl">
				People
			</h2>
			<ProjectManagerCard projectManager={projectManager} />
			<p className="text-muted-foreground">
				<strong className="text-foreground">Applied Education Technologies, TUM</strong> — the
				research group that maintains Hephaestus under the MIT license.{" "}
				<InlineLink href="https://aet.cit.tum.de/" external>
					Applied Education Technologies
				</InlineLink>
			</p>
			<div className="space-y-3 text-muted-foreground">
				<p>
					<strong className="text-foreground">Student theses</strong> — several parts of Hephaestus
					started as theses at AET.
				</p>
				<ul className="list-disc space-y-3 ps-5">
					<li>
						Florian Ehrenstorfer,{" "}
						<cite>
							Automated Detection and Visualization of Bad Practices for Novice Software Engineers
						</cite>{" "}
						(MSc, 2025): detection of bad practices from written guidelines, shown on a dashboard in
						Hephaestus.{" "}
						<InlineLink
							external
							aria-label="Thesis record for Florian Ehrenstorfer (opens in a new tab)"
							href="https://aet.cit.tum.de/theses/automated-detection-and-visualization-of-bad-practices-for-novice-software-engineers/"
						>
							Thesis record
						</InlineLink>
					</li>
					<li>
						Milena Serbinova,{" "}
						<cite>
							AI-Driven Mentor for Supporting Structured Reflection in Software Engineering
							Education
						</cite>{" "}
						(BSc, 2025): an AI mentor for goals and structured reflection.{" "}
						<InlineLink
							external
							aria-label="Thesis record for Milena Serbinova (opens in a new tab)"
							href="https://aet.cit.tum.de/theses/ai-driven-mentor-for-supporting-structured-reflection-in-software-engineering-education/"
						>
							Thesis record
						</InlineLink>
					</li>
				</ul>
				<p>These name who built what. They are not results about learning.</p>
			</div>
			<ContributorSection
				contributors={contributors}
				loading={isContributorsLoading}
				isError={isContributorsError}
			/>
		</section>
	);
}

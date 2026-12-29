import { Link } from "@tanstack/react-router";

import type { SiteReader } from "@/areas/site/OperatorText";
import { SiteDocument } from "@/areas/site/SiteDocument";
import { HephaestusFlame } from "@/components/brand/HephaestusFlame";
import { MetaRow } from "@/components/patterns/content/MetaRow";
import { DocLink } from "@/components/patterns/details/DocLink";
import { Section } from "@/components/patterns/page/Section";
import { InlineLink } from "@/components/ui/inline-link";
import type { RunningBuild } from "@/lib/running-build";
import {
	commitUrl,
	IDEAS_URL,
	LICENSE_URL,
	releaseNotesUrl,
	REPOSITORY_URL,
} from "@/lib/source-links";
import { hasText } from "@/lib/text";

import { type AboutPeopleProps, Contributors, Team } from "./AboutPeople";

export interface AboutPageProps {
	reader: SiteReader;
	people: AboutPeopleProps;
	/** What runs on this server. */
	build: RunningBuild;
	/** The name of a deployment that is not production. */
	environmentName?: string;
	/** Whether this server publishes Hephaestus in numbers. */
	showPublicUsage?: boolean;
}

/** What Hephaestus is, who makes it and how to take part. */
export function AboutPage({
	reader,
	people,
	build,
	environmentName,
	showPublicUsage = false,
}: AboutPageProps) {
	const { version, commit, branch } = build;
	return (
		<SiteDocument
			page="about"
			reader={reader}
			// The picture has room beside the flame, so the flame itself stands on the edge of the text.
			picture={<HephaestusFlame interactive className="-ms-2.5 w-14" />}
			title="About Hephaestus"
			lead="AI should expand what people are capable of, not just what they can get done. Hephaestus is an open-source AI mentor built to make mentoring available to more people."
			facts={
				<MetaRow
					captions={[
						environmentName,
						hasText(branch) && branch,
						<InlineLink key="version" tone="muted" external href={releaseNotesUrl(version)}>
							Version {version}
						</InlineLink>,
						// A developer's commit may not be on GitHub yet.
						hasText(commit) && hasText(branch) && (
							<span key="commit" className="font-mono">
								{commit.slice(0, 7)}
							</span>
						),
						hasText(commit) && !hasText(branch) && (
							<InlineLink key="commit" tone="muted" external href={commitUrl(commit)}>
								<span className="sr-only">Commit </span>
								<span className="font-mono">{commit.slice(0, 7)}</span>
							</InlineLink>
						),
						showPublicUsage && (
							<InlineLink key="usage" tone="muted" render={<Link to="/usage" />}>
								Hephaestus in numbers
							</InlineLink>
						),
					]}
				/>
			}
		>
			<Section size="lg" title="How Hephaestus helps you grow">
				<p>
					You can talk with Hephaestus about the skills you want to develop. It can use examples
					from your work to explain what you’re doing well and where you can improve. You can
					revisit the conversation as your goals change.
				</p>
				<p>
					Your team can give you a mentoring plan. You decide which milestones to keep and when
					you’ve reached them.
				</p>
			</Section>
			<Section size="lg" title="Feedback on your work">
				<p>
					Hephaestus reviews your work against the practices your team has agreed on. It doesn’t
					assess your performance.
				</p>
				<p>AI can make mistakes. Check the feedback against your work before you act on it.</p>
				<p>
					<DocLink doc="foundations">Read the Foundations</DocLink>
				</p>
			</Section>
			<Section size="lg" title="Who makes Hephaestus">
				<p>
					The{" "}
					<InlineLink tone="prose" external href="https://aet.cit.tum.de/">
						Applied Education Technologies
					</InlineLink>{" "}
					research group at the{" "}
					<InlineLink tone="prose" external href="https://www.tum.de/en/">
						Technical University of Munich
					</InlineLink>{" "}
					(TUM) maintains Hephaestus. Hephaestus is open source under the{" "}
					<InlineLink tone="prose" external href={LICENSE_URL}>
						MIT license
					</InlineLink>
					.
				</p>
				<p>
					<DocLink doc="research">Researchers at TUM</DocLink> study whether AI feedback helps
					developers apply engineering practices.
				</p>
				<Team members={people.team} />
			</Section>
			<Contributors {...people} />
			<Section size="lg" title="Take part">
				<ul className="space-y-2">
					<li>
						<InlineLink tone="prose" external href={REPOSITORY_URL}>
							View the source
						</InlineLink>
					</li>
					<li>
						<DocLink doc="contributorGuide">Read the contributor guide</DocLink>
					</li>
					<li>
						<InlineLink tone="prose" external href={IDEAS_URL}>
							Share an idea
						</InlineLink>
					</li>
					<li>
						<DocLink doc="firstSteps">Host Hephaestus</DocLink>
					</li>
				</ul>
			</Section>
		</SiteDocument>
	);
}

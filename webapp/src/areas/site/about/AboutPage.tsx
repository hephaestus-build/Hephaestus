import { Link } from "@tanstack/react-router";

import { cn } from "cn";
import type { SiteReader } from "@/areas/site/OperatorText";
import { SiteDocument, TEXT_COLUMN } from "@/areas/site/SiteDocument";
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
			lead="A good mentor asks questions you learn to ask yourself. We’re building Hephaestus to make that kind of mentoring available to more people."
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
			<div className={cn("space-y-3", TEXT_COLUMN)}>
				<p>
					Hephaestus is an open-source AI mentor. You choose what you want to learn. For example,
					you can rehearse asking a teammate for help and come back later to talk about how it went.
				</p>
				<p>
					As your goals change, you can pick up where you left off. Hephaestus doesn’t assess your
					performance. AI can make mistakes, so check its feedback against your work.
				</p>
				<p>
					<DocLink doc="foundations">Our principles</DocLink>
				</p>
			</div>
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
					(TUM) maintains Hephaestus.
				</p>
				<Team members={people.team} />
				<p>
					A different organization may run this server. Look for its contact details in the{" "}
					<InlineLink tone="prose" render={<Link to="/imprint" />}>
						Imprint
					</InlineLink>
					.
				</p>
			</Section>
			<Section size="lg" title="What we’re studying">
				<p>
					Researchers at TUM study whether AI feedback helps developers apply engineering practices.
				</p>
				<p>
					If this server invites you to take part in research, you decide. Saying no doesn’t change
					your access or feedback.
				</p>
				<p>
					<DocLink doc="research">The study and your choices</DocLink>
				</p>
			</Section>
			<Section size="lg" title="Source code and contributions">
				<p>
					Hephaestus uses the{" "}
					<InlineLink tone="prose" external href={LICENSE_URL}>
						MIT license
					</InlineLink>
					. If you run it yourself, you provide the hosting and choose the AI models.
				</p>
				<ul className="space-y-2">
					<li>
						<InlineLink tone="prose" external href={REPOSITORY_URL}>
							View source on GitHub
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
			<Contributors {...people} />
		</SiteDocument>
	);
}

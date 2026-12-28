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

import { AboutPeople, type AboutPeopleProps } from "./AboutPeople";

export interface AboutPageProps {
	reader: SiteReader;
	people: AboutPeopleProps;
	/** What runs on this server. */
	build: RunningBuild;
}

/** What Hephaestus is, who makes it and how to take part. */
export function AboutPage({ reader, people, build }: AboutPageProps) {
	const { version, commit } = build;
	return (
		<SiteDocument
			page="about"
			reader={reader}
			picture={<HephaestusFlame interactive className="w-24" />}
			title="About Hephaestus"
			lead="Hephaestus is a personal AI mentor that helps you think through decisions, rehearse conversations, and learn from your work."
			facts={
				<MetaRow
					captions={[
						<InlineLink key="version" tone="muted" external href={releaseNotesUrl(version)}>
							Version {version}
						</InlineLink>,
						hasText(commit) && (
							<InlineLink key="commit" tone="muted" external href={commitUrl(commit)}>
								<span className="sr-only">Commit </span>
								<span className="font-mono">{commit.slice(0, 7)}</span>
							</InlineLink>
						),
					]}
				/>
			}
		>
			<div className="space-y-3">
				<p>
					Start with something you want to learn or something Hephaestus noticed in your work. Try a
					suggestion and come back to talk about how it went.
				</p>
				<p>
					Hephaestus gets to know you through your conversations. It can draw on your personal goal,
					your recent work, and the feedback you’ve received.
				</p>
				<p>AI can make mistakes.</p>
			</div>
			<Section size="lg" title="How teams use Hephaestus">
				<p>
					A practice is a way of working your team agrees on. In practice reviews, Hephaestus can
					show what’s going well and suggest what to try next. A mentoring plan gives your team a
					shared goal and milestones you can adapt.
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
					Researchers at TUM study whether AI feedback helps developers apply engineering practices.{" "}
					<DocLink doc="research">Read about the research</DocLink>
				</p>
				<AboutPeople {...people} />
			</Section>
			<Section size="lg" title="Take part">
				<ul className="grid gap-3 @lg:grid-cols-2">
					<li>
						<InlineLink tone="prose" external href={IDEAS_URL}>
							Propose a change
						</InlineLink>
					</li>
					<li>
						<DocLink doc="contributorGuide">Read the contributor guide</DocLink>
					</li>
					<li>
						<InlineLink tone="prose" external href={REPOSITORY_URL}>
							View the source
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

import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import { ArrowRight } from "lucide-react";

import { InlineLink } from "@/components/common/InlineLink";
import { OutboundMark } from "@/components/common/outbound-link";
import { GitHubIcon, GitLabIcon, OutlineIcon, SlackIcon } from "@/components/icons/brand";
import { InstitutionalAttribution } from "@/components/layout/InstitutionalAttribution";
import { Button } from "@/components/ui/button";
import { docUrl } from "@/lib/docs-url";

import type { StyleWithCustomProperties } from "./custom-properties";
import { Hephaestus, HephaestusHand } from "./Hephaestus";
import section from "./LandingSection.module.css";
import styles from "./LandingStartSection.module.css";

const TOOLS = [
	{ name: "GitHub", Icon: GitHubIcon, at: "8%", up: 0.75, tilt: -14 },
	{ name: "GitLab", Icon: GitLabIcon, at: "32%", up: 1.3, tilt: -6 },
	{ name: "Slack", Icon: SlackIcon, at: "66%", up: 1.36, tilt: 7 },
	{ name: "Outline", Icon: OutlineIcon, at: "92%", up: 0.8, tilt: 15 },
];

/** Hephaestus keeps the four tools in the air. */
function Tools() {
	return (
		<figure>
			<div className={styles.juggles} aria-hidden="true">
				{TOOLS.map(({ name, Icon, at, up, tilt }) => (
					<span
						key={name}
						className={styles.tool}
						style={
							{
								"--at": at,
								"--up": `${up}`,
								"--tilt": `${tilt}deg`,
							} satisfies StyleWithCustomProperties
						}
					>
						<Icon />
					</span>
				))}
				<Hephaestus mood="curious" />
				<HephaestusHand side="left" />
				<HephaestusHand side="right" />
			</div>
			<figcaption className="mt-6 text-center text-base text-muted-foreground">
				I work with GitHub, GitLab, Slack and Outline.
			</figcaption>
		</figure>
	);
}

interface LandingStartSectionProps {
	onSignIn: () => void;
}

/** How to get Hephaestus, and who makes it. */
export function LandingStartSection({ onSignIn }: LandingStartSectionProps) {
	return (
		<div className="w-full border-y bg-muted/30 py-20 sm:py-28">
			<div className={cn(section.wrap, "grid items-center gap-14 lg:grid-cols-2 lg:gap-16")}>
				<section aria-labelledby="landing-start-heading">
					<h2 id="landing-start-heading" className={cn(section.headline, section.quiet)}>
						I’m starting with teams that build software.
					</h2>
					<p className="mt-6 max-w-xl text-lg leading-relaxed text-pretty text-muted-foreground sm:text-xl">
						Sign in at the address your team or course gives you. To run Hephaestus yourself,
						connect GitHub or GitLab and choose an AI model.
					</p>
					<div className="mt-8 flex flex-wrap items-center gap-3">
						<Button size="lg" onClick={onSignIn}>
							Sign in
							<ArrowRight data-icon="inline-end" />
						</Button>
						<Button
							size="lg"
							variant="outline"
							render={<a href={docUrl("firstSteps")} target="_blank" rel="noopener noreferrer" />}
						>
							Set up Hephaestus
							<OutboundMark />
						</Button>
						<Button
							size="lg"
							variant="outline"
							render={<a href={docUrl("useInACourse")} target="_blank" rel="noopener noreferrer" />}
						>
							Use Hephaestus in a course
							<OutboundMark />
						</Button>
					</div>
				</section>
				<Tools />
			</div>
			<section
				aria-labelledby="landing-project-heading"
				className={cn(section.wrap, "mt-20 sm:mt-28")}
			>
				<div className="grid items-center gap-6 border-t pt-10 md:grid-cols-[1fr_auto] md:gap-16">
					<div>
						<h2 id="landing-project-heading" className="text-2xl font-bold tracking-tight">
							I’m open source.
						</h2>
						<p className="mt-2 max-w-2xl text-base leading-relaxed text-pretty text-muted-foreground">
							The Applied Education Technologies group at the Technical University of Munich
							develops Hephaestus.
						</p>
						<p className="mt-3 flex flex-wrap gap-x-5 gap-y-2 text-base">
							<span className="text-muted-foreground">MIT license</span>
							<InlineLink href="https://github.com/hephaestus-build/Hephaestus" external>
								Code on GitHub
							</InlineLink>
							<InlineLink render={<Link to="/about" preload={false} />}>
								About the project and the research
							</InlineLink>
						</p>
					</div>
					<InstitutionalAttribution />
				</div>
			</section>
		</div>
	);
}

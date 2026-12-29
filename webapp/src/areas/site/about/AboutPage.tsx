import { Link } from "@tanstack/react-router";
import { LightbulbIcon, ServerIcon } from "lucide-react";
import type { ReactNode } from "react";

import { cn } from "cn";
import { InstitutionalAttribution } from "@/areas/site/landing/InstitutionalAttribution";
import type { SiteReader } from "@/areas/site/OperatorText";
import { SiteDocument } from "@/areas/site/SiteDocument";
import { HephaestusFlame } from "@/components/brand/HephaestusFlame";
import { GitHubIcon } from "@/components/icons/brand";
import { DocLink } from "@/components/patterns/details/DocLink";
import { TITLE_LINE } from "@/components/patterns/page/PageHeader";
import { Section } from "@/components/patterns/page/Section";
import { Badge } from "@/components/ui/badge";
import { Card, CardDescription, CardFooter, CardHeader, CardTitle } from "@/components/ui/card";
import { InlineLink, OutboundMark } from "@/components/ui/inline-link";
import { docUrl } from "@/lib/docs-url";
import type { RunningBuild } from "@/lib/running-build";
import { commitUrl, IDEAS_URL, releaseNotesUrl, REPOSITORY_URL } from "@/lib/source-links";
import { hasText } from "@/lib/text";

import { type AboutPeopleProps, Contributors, Leads } from "./AboutPeople";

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
	return (
		<SiteDocument
			page="about"
			reader={reader}
			width="reading"
			header={<Introduction />}
			facts={
				<>
					<Build build={build} environmentName={environmentName} />
					{showPublicUsage && (
						<InlineLink tone="muted" render={<Link to="/usage" />}>
							Hephaestus in numbers
						</InlineLink>
					)}
				</>
			}
		>
			<Section size="lg" title="Team">
				<div className="space-y-6 @2xl/surface:space-y-8">
					<div className="flex flex-col items-start gap-x-10 gap-y-4 @2xl/surface:flex-row @2xl/surface:items-center">
						<p className="flex-1 text-pretty">
							The{" "}
							<InlineLink tone="prose" external href="https://aet.cit.tum.de/">
								Applied Education Technologies
							</InlineLink>{" "}
							research group at the{" "}
							<InlineLink tone="prose" external href="https://www.tum.de/en/">
								Technical University of Munich
							</InlineLink>{" "}
							develops Hephaestus and{" "}
							<DocLink doc="research">studies how AI can help people learn</DocLink>.
						</p>
						<InstitutionalAttribution />
					</div>
					<Leads members={people.team} />
					<Contributors {...people} />
				</div>
			</Section>
			<Section size="lg" title="Take part">
				<ul className="grid gap-3 @2xl/surface:grid-cols-3">
					<Invitation
						icon={<LightbulbIcon />}
						title="Share your idea"
						action="Start a discussion"
						href={IDEAS_URL}
					>
						What would help you learn? Tell us what you’re missing.
					</Invitation>
					<Invitation
						icon={<GitHubIcon />}
						title="Build it with us"
						action="View on GitHub"
						href={REPOSITORY_URL}
					>
						Hephaestus is free and open source. Read the code and make your first change.
					</Invitation>
					<Invitation
						icon={<ServerIcon />}
						title="Bring it to your team"
						action="Set it up"
						href={docUrl("firstSteps")}
					>
						Run Hephaestus on your own server, for your team or your course.
					</Invitation>
				</ul>
			</Section>
		</SiteDocument>
	);
}

/** The purpose and the principles of `FOUNDATIONS.md`, in the words of that file. */
function Introduction() {
	return (
		<header className="grid items-center gap-x-10 gap-y-5 @2xl/surface:grid-cols-[minmax(0,1fr)_auto]">
			<div data-title-line className={cn(TITLE_LINE, "@2xl/surface:self-end")}>
				<h1 className="font-medium text-muted-foreground">About Hephaestus</h1>
			</div>
			<HephaestusFlame
				interactive
				mirrored
				className="w-44 justify-self-center @2xl/surface:col-start-2 @2xl/surface:row-span-2 @2xl/surface:row-start-1 @2xl/surface:w-64"
			/>
			<div className="space-y-4 @2xl/surface:self-start">
				<p className="text-2xl type-display text-balance @2xl/surface:text-4xl">
					AI should expand what people are capable of, not just what they can get done.
				</p>
				<p className="text-pretty">
					Hephaestus is an open-source AI mentor built to make mentoring available to more people.
					You choose what you want to learn and how much mentoring you want. As your goals change,
					the mentoring changes with them.
				</p>
				<p className="text-pretty">
					It is there to help you grow, not to assess you. And it makes it easier to learn from and
					support one another.
				</p>
			</div>
		</header>
	);
}

/** One thing that the reader can do next. The whole card is the link. */
function Invitation({
	icon,
	title,
	action,
	href,
	children,
}: {
	icon: ReactNode;
	title: string;
	action: string;
	href: string;
	children: ReactNode;
}) {
	return (
		<li className="flex">
			<Card
				size="sm"
				variant="interactive"
				className="w-full"
				render={<a href={href} target="_blank" rel="noopener noreferrer" />}
			>
				<CardHeader className="gap-y-3">
					<div className="flex items-center gap-3">
						<span
							aria-hidden
							className="flex size-10 shrink-0 items-center justify-center rounded-lg bg-highlight-wash text-highlight [&_svg]:size-5"
						>
							{icon}
						</span>
						<CardTitle render={<h3>{title}</h3>} />
					</div>
					<CardDescription>{children}</CardDescription>
				</CardHeader>
				<CardFooter className="mt-auto">
					<span className="font-medium text-highlight">
						{action}
						<OutboundMark />
					</span>
				</CardFooter>
			</Card>
		</li>
	);
}

/** What runs here, for a person who reports a problem. */
function Build({ build, environmentName }: Pick<AboutPageProps, "build" | "environmentName">) {
	const { version, commit, branch } = build;
	return (
		<>
			{hasText(environmentName) && <Badge variant="outline">{environmentName}</Badge>}
			<InlineLink tone="muted" external href={releaseNotesUrl(version)}>
				Version {version}
			</InlineLink>
			{hasText(branch) && <span>{branch}</span>}
			{/* A developer's commit may not be on GitHub yet. */}
			{hasText(commit) && hasText(branch) && (
				<span className="font-mono">{commit.slice(0, 7)}</span>
			)}
			{hasText(commit) && !hasText(branch) && (
				<InlineLink tone="muted" external href={commitUrl(commit)}>
					<span className="sr-only">Commit </span>
					<span className="font-mono">{commit.slice(0, 7)}</span>
				</InlineLink>
			)}
		</>
	);
}

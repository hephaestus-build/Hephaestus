import { Link } from "@tanstack/react-router";
import { ClockIcon, ServerIcon } from "lucide-react";
import type { ReactNode } from "react";
import { useWorkGlyph } from "@/integrations/registry";

import { InstitutionalAttribution } from "@/areas/site/landing/InstitutionalAttribution";
import type { SiteReader } from "@/areas/site/OperatorText";
import { SiteDocument } from "@/areas/site/SiteDocument";
import { HephaestusFlame } from "@/components/brand/HephaestusFlame";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { DocLink } from "@/components/patterns/details/DocLink";
import { TITLE_LINE } from "@/components/patterns/page/PageHeader";
import { Section } from "@/components/patterns/page/Section";
import { Badge } from "@/components/ui/badge";
import { Card, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { CopyButton } from "@/components/ui/copy-button";
import { InlineLink, OutboundMark } from "@/components/ui/inline-link";
import { providerGrammar } from "@/integrations/items/grammar";
import { SourceLabel } from "@/integrations/items/SourceLabel";
import { docUrl } from "@/lib/docs-url";
import { buildText, type RunningBuild } from "@/lib/running-build";
import {
	branchPullRequestUrl,
	BUG_REPORT_URL,
	commitUrl,
	IDEAS_URL,
	isRelease,
	releaseNotesUrl,
	REPOSITORY_URL,
	SUPPORT_URL,
} from "@/lib/source-links";
import { hasText } from "@/lib/text";

import { type AboutPeopleProps, Contributors, Leads } from "./AboutPeople";

export interface AboutPageProps {
	reader: SiteReader;
	people: AboutPeopleProps;
	/** What runs on this server. */
	build: RunningBuild;
	/** The name of a deployment that is not production. */
	environmentName?: string;
	/** Whether this server publishes the Statistics page. */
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
	const MessagesSquareIcon = useWorkGlyph("scm.discussion", "GITHUB");
	const LightbulbIcon = useWorkGlyph("scm.idea", "GITHUB");
	const GitPullRequestIcon = useWorkGlyph("scm.pull_request", "GITHUB");
	const BugIcon = useWorkGlyph("scm.bug", "GITHUB");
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
							Statistics
						</InlineLink>
					)}
				</>
			}
		>
			<Section size="lg" title="Who makes Hephaestus">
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
			<Section size="lg" title="Get Hephaestus">
				{reader === "signed-out" && (
					<p className="text-pretty">
						If your organization already runs Hephaestus, ask for its address and sign in there.
					</p>
				)}
				<ul>
					<LinkCard icon={<ServerIcon />} title="Self-host" href={docUrl("adminGuide")}>
						Run Hephaestus on your own server. The admin guide takes you through the setup.
					</LinkCard>
				</ul>
			</Section>
			<Section
				size="lg"
				title="Help and contributions"
				actions={
					<InlineLink tone="muted" size="sm" external href={REPOSITORY_URL}>
						<SourceLabel source={providerGrammar({ kinds: [] }).source({ provider: "GITHUB" })} />
					</InlineLink>
				}
			>
				<LinkCards>
					<LinkCard icon={<MessagesSquareIcon />} title="Ask for help" href={SUPPORT_URL}>
						Get help with setting up or using Hephaestus.
					</LinkCard>
					<LinkCard icon={<BugIcon />} title="Report a bug" href={BUG_REPORT_URL}>
						Tell us what went wrong.
					</LinkCard>
					<LinkCard icon={<LightbulbIcon />} title="Suggest a feature" href={IDEAS_URL}>
						Describe what you want to do and how the feature would help.
					</LinkCard>
					<LinkCard
						icon={<GitPullRequestIcon />}
						title="Contribute"
						href={docUrl("contributorGuide")}
					>
						Follow the contributor guide to make your first change.
					</LinkCard>
				</LinkCards>
				<p className="text-sm text-muted-foreground">
					Questions, bug reports and ideas are public on GitHub.
					{reader !== "signed-out" && (
						<>
							{" "}
							Without a GitHub account, you can{" "}
							<InlineLink
								tone="prose"
								render={
									<Link
										to="."
										search={(previous) => ({ ...previous, sendFeedback: true })}
										replace
										resetScroll={false}
									/>
								}
							>
								send feedback
							</InlineLink>{" "}
							here.
						</>
					)}
				</p>
			</Section>
		</SiteDocument>
	);
}

/** The purpose and the principles of `FOUNDATIONS.md`, in the words of that file. */
function Introduction() {
	return (
		<header className="space-y-5 @2xl/surface:space-y-7">
			<div data-title-line className={TITLE_LINE}>
				<h1 className="font-semibold text-muted-foreground">About Hephaestus</h1>
			</div>
			<div className="grid items-center gap-y-4 @2xl/surface:grid-cols-[minmax(0,1fr)_36%]">
				<HephaestusFlame
					interactive
					mirrored
					className="w-40 justify-self-center @2xl/surface:col-start-2 @2xl/surface:row-start-1 @2xl/surface:w-full"
				/>
				<div className="space-y-5 @2xl/surface:col-start-1 @2xl/surface:row-start-1">
					<p className="text-3xl type-display text-balance @2xl/surface:text-4xl @3xl/surface:text-5xl">
						AI should expand{" "}
						<span className="text-highlight">
							what people are <span className="whitespace-nowrap">capable of,</span>
						</span>{" "}
						not just what they can get done.
					</p>
					<p className="text-lg text-pretty">
						Hephaestus is an open-source AI mentor built to make mentoring available to more people.
					</p>
				</div>
			</div>
			<div className="grid gap-x-8 gap-y-3 text-pretty @2xl/surface:grid-cols-2">
				<p>
					You choose what you want to learn and how much mentoring you want. As your goals change,
					the mentoring changes with them.
				</p>
				<p>
					It is there to help you grow, not to assess you. And it makes it easier to learn from and
					support one another.
				</p>
			</div>
		</header>
	);
}

function LinkCards({ children }: { children: ReactNode }) {
	return <ul className="grid gap-3 @xl/surface:grid-cols-2">{children}</ul>;
}

/** One place that the reader can go to. The whole card is the link. */
function LinkCard({
	icon,
	title,
	href,
	children,
}: {
	icon: ReactNode;
	title: string;
	href: string;
	children: ReactNode;
}) {
	return (
		<li className="flex min-w-0">
			<Card
				size="sm"
				variant="interactive"
				className="w-full"
				render={<a href={href} target="_blank" rel="noopener noreferrer" />}
			>
				<CardHeader>
					<div className="flex items-start gap-3">
						<span
							aria-hidden
							className="flex size-10 shrink-0 items-center justify-center rounded-lg bg-highlight-wash text-highlight [&_svg]:size-5"
						>
							{icon}
						</span>
						<div className="space-y-1">
							<CardTitle
								render={
									<h3>
										{title}
										<OutboundMark />
									</h3>
								}
							/>
							<CardDescription>{children}</CardDescription>
						</div>
					</div>
				</CardHeader>
			</Card>
		</li>
	);
}

/** What runs here. A release on production is its version. Any other server also needs its commit and its age. */
function Build({ build, environmentName }: Pick<AboutPageProps, "build" | "environmentName">) {
	const TagIcon = useWorkGlyph("scm.release", "GITHUB");
	const GitCommitHorizontalIcon = useWorkGlyph("scm.commit", "GITHUB");
	const GitBranchIcon = useWorkGlyph("scm.branch", "GITHUB");
	const { version, branch, commit, startedAt } = build;
	const isPlainRelease = isRelease(version) && !hasText(environmentName);
	return (
		<div className="flex min-w-0 flex-wrap items-center gap-x-4 gap-y-2">
			{hasText(environmentName) && (
				<Badge variant="warning" wrap>
					{environmentName}
				</Badge>
			)}
			<div className="flex min-w-0 items-center gap-2">
				<TagIcon aria-hidden className="size-4 shrink-0" />
				{isRelease(version) ? (
					<InlineLink tone="muted" external href={releaseNotesUrl(version)}>
						Version {version}
					</InlineLink>
				) : (
					<span className="wrap-anywhere">{version}</span>
				)}
				<CopyButton
					aria-label="Copy version details"
					value={buildText(environmentName ?? "This instance", build)}
				/>
			</div>
			{hasText(branch) && (
				<InlineLink
					tone="muted"
					external
					href={branchPullRequestUrl(branch)}
					className="min-w-0 wrap-anywhere"
				>
					<GitBranchIcon aria-hidden className="me-1.5 inline size-4 align-text-bottom" />
					<span className="sr-only">Pull request for </span>
					{branch}
				</InlineLink>
			)}
			{hasText(commit) && !isPlainRelease && (
				<div className="flex items-center gap-1.5">
					<GitCommitHorizontalIcon aria-hidden className="size-4" />
					{/* A developer’s commit may not be on GitHub yet. */}
					<InlineLink tone="muted" external href={hasText(branch) ? undefined : commitUrl(commit)}>
						<span className="sr-only">Commit </span>
						<span className="font-mono">{commit.slice(0, 7)}</span>
					</InlineLink>
				</div>
			)}
			{hasText(startedAt) && !isPlainRelease && (
				<span>
					<ClockIcon aria-hidden className="me-1.5 inline size-4 align-text-bottom" />
					Started <RelativeTime value={startedAt} />
				</span>
			)}
		</div>
	);
}

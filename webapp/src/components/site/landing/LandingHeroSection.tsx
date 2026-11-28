import { cn } from "cn";
import { CircleCheck, MessageSquare, Square } from "lucide-react";
import { motion, stagger } from "motion/react";
import { LandingSignInCta } from "@/components/auth/LandingSignInCta";
import { OutboundMark } from "@/components/common/outbound-link";
import { GitHubIcon, GitLabIcon, OutlineIcon, SlackIcon } from "@/components/icons/brand";
import { FeedbackTrustNote } from "@/components/site/FeedbackTrustNote";
import { Badge } from "@/components/ui/badge";
import { buttonVariants } from "@/components/ui/button";
import { useMediaQuery } from "@/hooks/use-media-query";
import { formatNumber } from "@/lib/numbers";
import {
	LandingCluster,
	LandingFeedbackCard,
	LandingGlow,
	LandingSpeechFigure,
	landingEase,
	LandingMeta,
	LandingMetaRow,
	LandingQuote,
	LandingSceneList,
	LandingWorkCard,
} from "./LandingVisuals";
import styles from "./LandingVisuals.module.css";

interface LandingHeroSectionProps {
	onSignIn: () => void;
}

const itemVariants = {
	hidden: { opacity: 0, y: 16 },
	visible: { opacity: 1, y: 0, transition: { duration: 0.6, ease: landingEase } },
};

/** Groups from the shipped catalog, so each chip wears the colour and icon it has in the product. */
const groups = {
	issues: { color: "violet", icon: "FileText" },
	packaging: { color: "sky", icon: "Package" },
	reviewing: { color: "teal", icon: "Eye" },
	responding: { color: "cyan", icon: "MessageSquareReply" },
};

function Diffstat({ added, removed }: { added: number; removed: number }) {
	const greenSquares = Math.max(1, Math.round((added / (added + removed)) * 5));
	return (
		<span className="inline-flex items-center gap-1.5 font-mono">
			{/* Fixed locale: the scene is captured as a committed image, and a grouping separator
			    that follows the capturing machine's locale would rewrite that image in CI. */}
			<span className="text-success">+{formatNumber(added)}</span>
			<span className="text-destructive">−{formatNumber(removed)}</span>
			<span className="flex gap-px" aria-hidden="true">
				{[0, 1, 2, 3, 4].map((index) => (
					<span
						key={index}
						className={cn(
							"size-2 rounded-xs",
							index < greenSquares ? "bg-success" : "bg-destructive",
						)}
					/>
				))}
			</span>
		</span>
	);
}

function ReviewComment({
	author,
	initials,
	children,
}: {
	author: string;
	initials: string;
	children: string;
}) {
	return (
		<div className="flex flex-col gap-1.5 px-3 pb-3">
			<span className="flex items-center gap-1.5 text-2xs text-muted-foreground">
				<span
					className="flex size-4 items-center justify-center rounded-full bg-muted text-2xs font-semibold text-foreground"
					aria-hidden="true"
				>
					{initials}
				</span>
				<span className="font-medium text-foreground">{author}</span>
				commented 2 days ago
			</span>
			<p
				className={cn(
					styles.commentBubble,
					"rounded-lg border border-border bg-muted/40 px-2.5 py-1.5 text-xs leading-relaxed text-foreground",
				)}
			>
				{children}
			</p>
		</div>
	);
}

/**
 * The story the hero tells, without the copy beside it. Exported so the asset pipeline can
 * capture it on its own: a screenshot of the whole hero repeats its headline next to whatever
 * heading the page already has.
 */
export function HeroScene() {
	return (
		<div className={styles.heroScene}>
			<LandingGlow className={styles.heroGlowLeft} />
			<LandingGlow className={styles.heroGlowRight} />
			<LandingGlow className={styles.heroGlowBottom} />

			<LandingSceneList>
				<LandingCluster placement={{ column: 1, row: 1 }} delay={0}>
					<LandingWorkCard state="open" reference="#412" title="Export reports to CSV" rotate={-3}>
						<LandingQuote>“Users want to download their reports.”</LandingQuote>
					</LandingWorkCard>
					<LandingFeedbackCard
						group={groups.issues}
						practice="Define a checkable outcome"
						lead="No acceptance criteria."
						rotate={2.5}
					>
						<ul className="flex flex-col gap-1">
							{["Which columns?", "How many rows?", "Who may export?"].map((item) => (
								<li key={item} className="flex items-center gap-1.5 text-xs">
									<Square className="size-3 shrink-0 text-muted-foreground" aria-hidden="true" />
									{item}
								</li>
							))}
						</ul>
					</LandingFeedbackCard>
				</LandingCluster>

				<LandingCluster placement={{ column: 1, row: 2, offset: "1rem" }} delay={0.08}>
					<LandingWorkCard state="ready" reference="#418" title="Add CSV export" rotate={3}>
						<ul className="flex flex-col gap-0.5 border-t border-border/70 px-3 py-2">
							{["export/CsvWriter.ts", "billing/InvoiceService.ts", "config/application.yaml"].map(
								(path) => (
									<li key={path} className="truncate font-mono text-2xs text-muted-foreground">
										{path}
									</li>
								),
							)}
						</ul>
						<LandingMetaRow>
							<Diffstat added={1240} removed={380} />
							<LandingMeta>34 files</LandingMeta>
						</LandingMetaRow>
					</LandingWorkCard>
					<LandingFeedbackCard
						group={groups.packaging}
						practice="Keep the change reviewable"
						lead="The invoice rename does not belong in a CSV export."
						rotate={-2.5}
					/>
				</LandingCluster>

				<LandingCluster placement={{ column: 3, row: 1, offset: "1rem" }} delay={0.16}>
					<LandingWorkCard title="Review on “Add CSV export”" rotate={3}>
						<ReviewComment author="maria-k" initials="MK">
							This may fail on large exports.
						</ReviewComment>
					</LandingWorkCard>
					<LandingFeedbackCard
						group={groups.reviewing}
						practice="Leave specific, actionable review comments"
						lead="Name the case and what would settle the concern."
						rotate={-2.5}
					/>
				</LandingCluster>

				<LandingCluster placement={{ column: 3, row: 2, offset: "1rem" }} delay={0.24}>
					<LandingWorkCard state="merged" title="Add CSV export" rotate={-2.5}>
						<LandingMetaRow>
							<LandingMeta icon={CircleCheck} tone="success">
								12 checks passed
							</LandingMeta>
							<LandingMeta icon={MessageSquare} tone="warning">
								1 unresolved
							</LandingMeta>
						</LandingMetaRow>
					</LandingWorkCard>
					<LandingFeedbackCard
						group={groups.responding}
						practice="Resolve open threads before merging"
						lead="The large-export concern is unresolved. Follow up in the thread."
						rotate={2.5}
					/>
				</LandingCluster>

				<LandingCluster placement={{ column: "full", row: 3 }} delay={0.32}>
					<LandingSpeechFigure
						className={styles.heroSpeech}
						lead="Start with #412, not the pull request."
						body="Write the acceptance criteria down and the scope stops moving. The review gets short."
					/>
				</LandingCluster>
			</LandingSceneList>
		</div>
	);
}

export function LandingHeroSection({ onSignIn }: LandingHeroSectionProps) {
	const reduceMotion = useMediaQuery("(prefers-reduced-motion: reduce)");
	return (
		<section
			aria-labelledby="landing-hero-heading"
			className="w-full overflow-x-clip bg-background py-12 text-foreground sm:py-16 lg:py-20"
		>
			<motion.div
				initial={reduceMotion ? false : "hidden"}
				animate="visible"
				variants={{ hidden: {}, visible: { transition: { delayChildren: stagger(0.09) } } }}
				className={cn(
					styles.heroCanvas,
					"relative mx-auto flex w-full max-w-7xl flex-col items-center px-4 text-center md:px-6",
				)}
			>
				<motion.div className={cn(styles.heroCopy, "flex flex-col items-center")}>
					<Badge
						render={<motion.p variants={itemVariants} />}
						variant="highlight"
						size="lg"
						className="relative z-10"
					>
						An open-source AI mentor for learning through real project work
					</Badge>

					<motion.h1
						variants={itemVariants}
						id="landing-hero-heading"
						className="relative z-10 mt-5 max-w-3xl text-4xl font-bold tracking-display text-balance sm:text-5xl md:text-6xl"
					>
						Get better at the work you{" "}
						<span className="relative inline-block whitespace-nowrap">
							already do
							<span
								className={cn(styles.headlineMark, "absolute -right-1 -bottom-1 -left-1 -z-10")}
								aria-hidden="true"
							/>
						</span>
						.
					</motion.h1>

					<motion.p
						variants={itemVariants}
						className="relative z-10 mt-6 max-w-2xl text-lg leading-relaxed text-pretty sm:text-xl"
					>
						<span className="font-semibold text-foreground">
							Start with software engineering: get feedback on pull requests and issues, see what it
							is based on, and decide what to try next.
						</span>
					</motion.p>

					<motion.div
						variants={itemVariants}
						data-readme-actions
						className="relative z-10 mt-3 max-w-2xl"
					>
						<FeedbackTrustNote className="text-base leading-relaxed text-pretty text-muted-foreground" />
					</motion.div>

					<motion.div
						variants={itemVariants}
						data-readme-actions
						className="relative z-10 mt-8 flex w-full flex-col items-center gap-3 sm:w-auto sm:flex-row"
					>
						<LandingSignInCta
							onSignIn={onSignIn}
							size="lg"
							className="h-11 w-full shadow-lg shadow-primary/10 sm:w-auto"
						/>
						<a
							href="https://github.com/hephaestus-build/Hephaestus"
							target="_blank"
							rel="noopener noreferrer"
							className={cn(
								buttonVariants({ variant: "outline", size: "lg" }),
								"h-11 w-full sm:w-auto",
							)}
						>
							<GitHubIcon data-icon="inline-start" className="size-4" />
							View on GitHub
							<OutboundMark />
						</a>
					</motion.div>

					<motion.p
						variants={itemVariants}
						className="relative z-10 mt-5 flex flex-wrap items-center justify-center gap-2 text-sm text-muted-foreground"
					>
						<span>Works with</span>
						<Badge variant="secondary" size="lg">
							<GitHubIcon />
							GitHub
						</Badge>
						<Badge variant="secondary" size="lg">
							<GitLabIcon />
							GitLab
						</Badge>
						<Badge variant="secondary" size="lg">
							<SlackIcon />
							Slack
						</Badge>
						<Badge variant="secondary" size="lg">
							<OutlineIcon />
							Outline
						</Badge>
					</motion.p>
				</motion.div>

				<figure className={cn(styles.heroFigure, "relative w-full")}>
					<HeroScene />
					<figcaption className="sr-only">
						One change through a project. Issue #412 has no acceptance criteria. The pull request
						grows to 34 files. A reviewer raises a vague concern about large exports. The pull
						request merges with that thread unresolved. Hephaestus points back to the issue as the
						place to start.
					</figcaption>
				</figure>
			</motion.div>
		</section>
	);
}

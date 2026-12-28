import { ArrowRightIcon, ChevronRightIcon, HistoryIcon } from "lucide-react";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { entryLabel } from "@/lib/navigation-labels";

import { cn } from "cn";

import type { ProfileReviewRef } from "@/api/types.gen";
import type { StandingCounts } from "@/areas/reviews/vocabulary/standing-counts";
import {
	StandingSummaryBox,
	type StandingSummaryBoxProps,
} from "@/areas/reviews/vocabulary/StandingSummaryBox";

import { InfoLines, InfoTip } from "@/components/patterns/content/InfoTip";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { statusToneClass } from "@/components/patterns/status/status-def";
import { countsTogether } from "@/components/practice-vocabulary/feedback-text";
import {
	ALL_PRACTICE_GROUPS_LEVEL,
	REVIEWS_LEVEL,
	reviewLevel,
} from "@/components/practice-vocabulary/practice-profile-address";
import {
	COMPLETED_WITHOUT_TEXT,
	isActiveReview,
	OWN_REVIEW_STATUS_DEFS,
	reviewProgressWords,
	shownReviewStatusDef,
} from "@/components/practice-vocabulary/review-status-defs";
import { Badge } from "@/components/ui/badge";
import { buttonVariants } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { useNow } from "@/hooks/use-now";
import { asDate, formatDayTime } from "@/lib/dates";

export interface PracticeProfilePageHeaderProps {
	/**
	 * The newest review of the reader's work, which the chip below the tabs describes and which
	 * opens the reviews of their work. Absent until a review records an observation.
	 */
	latestReview?: ProfileReviewRef;
	/** A review of the reader's work with no observations to open. */
	attempt?: ProfileReviewRef;
	/** How many practices sit at each standing; the ring and the legend are drawn from these. */
	counts: StandingCounts;
	/**
	 * Every workspace practice has a standing, reviewed or not, so zero here is a workspace with no
	 * practices.
	 */
	practiceCount: number;
	groupCount: number;
	loading?: boolean;
	standingFilter?: StandingSummaryBoxProps["filter"];
	directLatest?: boolean;
}

export const PRACTICE_PROFILE_TITLE = entryLabel("practice-profile");

/**
 * What a first visit needs to know, in the page's own voice: what is reviewed. Each part of the page
 * explains itself in an (i) beside it.
 */
export const PRACTICE_PROFILE_INTRO = "See how your recent work meets your workspace’s practices.";

/**
 * Who can see what on the Practice profile. The (i) beside the intro says it, from here.
 */
export const PROFILE_AUDIENCE =
	"Only you can open your Practices page and read your responses, including disagreements. Workspace admins see practice results without your name. Anyone with access to the work can read feedback posted there.";

/** Who can see the page: a fact the reader keeps, so it stays beside the intro (onboarding rule 9). */
const AUDIENCE_INFO = (
	<InfoTip label="Who can see this page">
		<p>{PROFILE_AUDIENCE}</p>
	</InfoTip>
);

/** What the ring and its counts mean, beside them. The registry's sentence for each standing stays on its badge. */
const STANDING_INFO = (
	<InfoTip
		label="About your standing"
		// Over the summary's link, which covers the whole box for a pointer.
		className="relative z-10"
		lead="Reviews of your recent work determine your standing for each practice. It is not a grade."
	>
		<InfoLines
			lines={[
				{
					term: "The ring",
					text: "counts your practices by standing. Gray means no standing yet.",
				},
				{
					term: "A practice",
					text: "describes how your team works. A practice group brings related practices together.",
				},
			]}
		/>
	</InfoTip>
);

export function PracticeProfilePageHeader({
	latestReview,
	attempt,
	counts,
	practiceCount,
	groupCount,
	loading = false,
	standingFilter,
	directLatest,
}: PracticeProfilePageHeaderProps) {
	return (
		<div className="flex min-w-0 flex-col gap-5">
			<PageHeader
				title={PRACTICE_PROFILE_TITLE}
				description={
					<>
						{PRACTICE_PROFILE_INTRO} {AUDIENCE_INFO}
					</>
				}
				status={
					loading ? (
						<Skeleton className="h-6 w-64 max-w-full @max-md/page-header:h-11" />
					) : (
						<div className="flex max-w-full min-w-0 flex-wrap items-center gap-2">
							{attempt !== undefined && <LatestReviewChip attempt={attempt} />}
							{(latestReview !== undefined || attempt === undefined) && (
								<LatestReviewChip review={latestReview} direct={directLatest} />
							)}
						</div>
					)
				}
			/>
			{/* One link names the destination and covers the card with a pseudo-element, so the whole
			    card is the pointer path while the words stay the keyboard path. The words turn to the
			    accent while the card is hovered, as every inline link on the practice surfaces does on
			    its own hover. */}
			<div>
				<StandingSummaryBox
					layout="fill"
					label={
						practiceCount === 0 ? "No practices set up yet" : countLabel(practiceCount, groupCount)
					}
					counts={counts}
					filter={standingFilter}
					loading={loading}
					info={STANDING_INFO}
					className="group/panel group/link relative transition-colors duration-150 focus-within:bg-accent/50 hover:bg-accent/50 motion-reduce:transition-none"
				>
					<InlineLink
						render={<DetailStackLink entry={ALL_PRACTICE_GROUPS_LEVEL} />}
						tone="action"
						size="sm"
						className={cn(
							"w-full whitespace-nowrap sm:w-auto sm:shrink-0 sm:self-center",
							standingFilter === undefined && "after:absolute after:inset-0",
						)}
					>
						See all practice groups
						<ArrowRightIcon
							className="size-3.5 shrink-0 transition-transform duration-150 ease-enter motion-safe:group-hover/panel:translate-x-0.5 motion-reduce:transition-none rtl:rotate-180 rtl:motion-safe:group-hover/panel:-translate-x-0.5"
							aria-hidden
						/>
					</InlineLink>
				</StandingSummaryBox>
			</div>
		</div>
	);
}

const { RUNNING } = OWN_REVIEW_STATUS_DEFS;

/** An attempt without a recorded observation has no review to open yet. */
export function LatestReviewChip({
	review,
	attempt,
	direct,
}: {
	review?: ProfileReviewRef;
	attempt?: ProfileReviewRef;
	direct?: boolean;
}) {
	const today = new Date(useNow());
	const entry = attempt ?? review;
	if (!entry) {
		return (
			<Badge variant="muted">
				<HistoryIcon aria-hidden />
				No review recorded yet
			</Badge>
		);
	}
	const { status } = entry;
	const def =
		status === null
			? RUNNING
			: shownReviewStatusDef(
					OWN_REVIEW_STATUS_DEFS,
					status,
					entry.progress,
					entry.feedbackAfterReview,
				);
	const running = status !== null && isActiveReview(status);
	const stopped = status === "FAILED" || status === "CANCELLED";
	const showStatus = attempt !== undefined || running || def === COMPLETED_WITHOUT_TEXT;
	const Icon = showStatus ? def.icon : HistoryIcon;
	const at = asDate(entry.at);
	const progress =
		running || attempt !== undefined ? reviewProgressWords(entry.progress) : undefined;
	const work = showStatus ? `on ${entry.item.label}` : `after ${entry.item.label}`;
	const detail = stopped && !showStatus ? "stopped before it finished" : work;
	const content = (
		<>
			<Icon
				aria-hidden
				className={showStatus ? statusToneClass(def.badgeVariant) : "text-muted-foreground"}
			/>
			<span className="flex min-w-0 flex-wrap items-baseline gap-x-1.5 gap-y-0.5 text-start leading-4">
				<span className="max-w-full font-semibold wrap-anywhere">
					{showStatus ? `Review ${def.label.toLowerCase()}` : "Latest review"}
				</span>
				{!showStatus && at && (
					<time dateTime={at.toISOString()} className="text-muted-foreground">
						{formatDayTime(at, today)}
					</time>
				)}
				{progress !== undefined && <span className="text-muted-foreground">{progress}</span>}
				<span className="min-w-0 truncate text-muted-foreground @max-md/page-header:basis-full">
					{detail}
				</span>
			</span>
		</>
	);
	if (attempt !== undefined) {
		return (
			<span className="inline-flex max-w-full items-center gap-1.5 rounded-md bg-muted px-2 py-1 text-xs [&>svg]:size-3.5 [&>svg]:shrink-0">
				{content}
			</span>
		);
	}
	return (
		<DetailStackLink
			entry={direct === true && review !== undefined ? reviewLevel(review.reviewId) : REVIEWS_LEVEL}
			className={cn(
				buttonVariants({ variant: "outline", size: "xs" }),
				"max-w-full gap-1.5 py-1 font-normal",
			)}
		>
			{content}
			<ChevronRightIcon data-icon="inline-end" aria-hidden className="rtl:rotate-180" />
		</DetailStackLink>
	);
}

/** "16 practices in 5 groups": one clause, so both counts are digits as soon as either is. */
function countLabel(practiceCount: number, groupCount: number): string {
	return countsTogether([
		{ n: practiceCount, one: "practice", many: "practices" },
		{ n: groupCount, one: "group", many: "groups" },
	]).join(" in ");
}

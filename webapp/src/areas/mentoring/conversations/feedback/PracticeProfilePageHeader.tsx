import { ChevronRightIcon, HistoryIcon } from "lucide-react";
import type { ReactNode } from "react";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { ItemReference } from "@/integrations/items/ItemReference";
import { entryLabel } from "@/lib/navigation-labels";

import { cn } from "cn";

import type { ProfileReviewRef } from "@/api/types.gen";

import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { statusToneClass } from "@/components/patterns/status/status-def";
import { REVIEWS_LEVEL } from "@/components/practice-vocabulary/practice-profile-address";
import {
	COMPLETED_WITHOUT_TEXT,
	isActiveReview,
	OWN_REVIEW_STATUS_DEFS,
	reviewProgressWords,
	shownReviewStatusDef,
} from "@/components/practice-vocabulary/review-status-defs";
import { Badge } from "@/components/ui/badge";
import { buttonVariants } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useNow } from "@/hooks/use-now";
import { asDate, formatDayTime } from "@/lib/dates";

export interface PracticeProfilePageHeaderProps {
	/**
	 * The newest review of the reader's work, which the chip below the tabs describes and which
	 * opens the reviews of their work. Absent until a review records a check.
	 */
	latestReview?: ProfileReviewRef;
	/** A review of the reader's work with no checks to open. */
	attempt?: ProfileReviewRef;
	/** How the reader stands in the practices, under the header. The list of feedback alone has none. */
	standing?: ReactNode;
	/** The sidebar entry of the page. */
	title?: string;
	description?: string;
	loading?: boolean;
}

export const PRACTICE_PROFILE_TITLE = entryLabel("practice-profile");

/**
 * What a first visit needs to know, in the page's own voice: what is reviewed, and who reads an answer. A rating
 * saves at once, so the page says so before it. Each part of the page explains itself in an (i) beside it.
 */
export const PRACTICE_PROFILE_INTRO =
	"See how your recent work meets your workspace’s practices. Your workspace admins can read your new answers to feedback.";

/** Mentoring: Feedback, the same cards as on Practices: Yours without the standing. */
export const YOUR_FEEDBACK = {
	title: entryLabel("your-feedback"),
	description:
		"Read what Hephaestus found in your recent work, and answer it. Your workspace admins can read your new answers to feedback.",
	errorTitle: "We could not load your feedback",
};

export function PracticeProfilePageHeader({
	latestReview,
	attempt,
	standing,
	title = PRACTICE_PROFILE_TITLE,
	description = PRACTICE_PROFILE_INTRO,
	loading = false,
}: PracticeProfilePageHeaderProps) {
	return (
		<div className="flex min-w-0 flex-col gap-5">
			<PageHeader
				title={title}
				description={description}
				status={
					loading ? (
						<Skeleton className="h-6 w-64 max-w-full @max-md/page-header:h-11" />
					) : (
						<div className="flex max-w-full min-w-0 flex-wrap items-center gap-2">
							{attempt !== undefined && <LatestReviewChip attempt={attempt} />}
							{(latestReview !== undefined || attempt === undefined) && (
								<LatestReviewChip review={latestReview} />
							)}
						</div>
					)
				}
			/>
			{standing}
		</div>
	);
}

const { RUNNING } = OWN_REVIEW_STATUS_DEFS;

/** An attempt without a recorded check has no review to open yet. */
function LatestReviewChip({
	review,
	attempt,
}: {
	review?: ProfileReviewRef;
	attempt?: ProfileReviewRef;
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
	const work = (
		<>
			{showStatus ? "on" : "after"}{" "}
			<ItemReference to={entry.item.reference} level="short" interactive={false} />
		</>
	);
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
				{/* The mark of the work is made for text-sm. Here it takes the size of the chip's own icon. */}
				<span className="min-w-0 truncate text-muted-foreground @max-md/page-header:basis-full [&_svg]:size-3">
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
			entry={REVIEWS_LEVEL}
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

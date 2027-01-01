import type { ReactNode } from "react";

import { cn } from "cn";

import { InfoLines, InfoTip } from "@/components/patterns/content/InfoTip";
import { statusToneClass, statusValues } from "@/components/patterns/status/status-def";
import { Skeleton } from "@/components/ui/skeleton";

import { QUESTION_STATUS_DEFS, type QuestionStatusCounts } from "./question-status";
import { QuestionStatusCountList } from "./QuestionStatusCountList";
import { QuestionStatusRing } from "./QuestionStatusRing";

export interface QuestionStatusSummaryProps {
	/** What the ring counts: "12 questions in 4 competencies", "5 questions". */
	label: string;
	/** How many questions have each status (`countQuestionStatuses`). */
	counts: QuestionStatusCounts;
	loading?: boolean;
	/** `fit` is as wide as its content, beside a title. `fill` is a card across the page. */
	layout?: "fit" | "fill";
	/** Where the summary leads, at its end. It stands while the counts load. */
	children?: ReactNode;
	className?: string;
}

const STATUS_LINES = statusValues(QUESTION_STATUS_DEFS).map((status) => {
	const { label, description, badgeVariant } = QUESTION_STATUS_DEFS[status];
	return { term: label, text: description, swatchClass: statusToneClass(badgeVariant) };
});

/**
 * The reader's own questions by status: a ring, what it counts, and one count for each status. The
 * (i) says what each status means. Only for the reader's own work: a screen that shows everyone has
 * no status to count.
 */
export function QuestionStatusSummary({
	label,
	counts,
	loading = false,
	layout = "fit",
	children,
	className,
}: QuestionStatusSummaryProps) {
	return (
		<div
			className={cn(
				"items-center rounded-xl border bg-background p-4",
				layout === "fit" ? "inline-flex max-w-full gap-4" : "flex w-full flex-wrap gap-x-6 gap-y-3",
				className,
			)}
		>
			{loading ? (
				<Skeleton className="size-15 shrink-0 rounded-full" />
			) : (
				<QuestionStatusRing counts={counts} />
			)}
			<div className={cn("flex min-w-0 flex-1 flex-col gap-1.5", layout === "fill" && "basis-40")}>
				{loading ? (
					<>
						<Skeleton className="h-4 w-36" />
						<Skeleton className="h-5 w-64 max-w-full" />
					</>
				) : (
					<>
						<span className="text-xs font-semibold text-muted-foreground">
							{label}{" "}
							<InfoTip
								label="About the statuses"
								lead="Each question has a status from your newest answered work."
							>
								<InfoLines lines={STATUS_LINES} />
							</InfoTip>
						</span>
						<QuestionStatusCountList counts={counts} aria-label="Questions by status" />
					</>
				)}
			</div>
			{children}
		</div>
	);
}

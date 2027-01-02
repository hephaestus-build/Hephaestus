import { cn } from "cn";
import { useId } from "react";
import { isKnownValue } from "@/components/patterns/status/status-def";
import {
	INCONCLUSIVE_REASONS,
	NO_ANSWER_DEFS,
	optionDef,
	resultDef,
} from "@/domain/reviews/check-answer";
import { INDENT, ListSkeleton, LoadError, Truncated } from "~/components/report/report-parts";
import type { Loadable } from "~/components/report/report-summary";
import type { CheckPage, CheckRow } from "~/shared/review-context";

export interface CheckListProps {
	checks: Loadable<CheckPage>;
	onRetry: () => void;
}

function answerOf(row: CheckRow) {
	if (row.status === "NOT_APPLICABLE") {
		return NO_ANSWER_DEFS.NOT_APPLICABLE;
	}
	if (row.status === "INCONCLUSIVE") {
		return NO_ANSWER_DEFS.INCONCLUSIVE;
	}
	if (row.value != null && row.unit != null && row.unit !== "") {
		return resultDef({
			status: "ANSWERED",
			answer: { form: "measurement", value: row.value, of: row.total, unit: row.unit },
		});
	}
	if (row.answer == null || row.answer === "") {
		return NO_ANSWER_DEFS.INCONCLUSIVE;
	}
	return optionDef({ key: row.id, label: row.answer, interpretation: row.interpretation });
}

function Check({ row }: { row: CheckRow }) {
	const { icon: Icon, label, badgeVariant } = answerOf(row);
	const reason =
		row.status === "INCONCLUSIVE" &&
		row.inconclusiveReason !== undefined &&
		isKnownValue(INCONCLUSIVE_REASONS, row.inconclusiveReason)
			? INCONCLUSIVE_REASONS[row.inconclusiveReason]
			: undefined;
	return (
		<li className={cn(INDENT, "flex min-w-0 items-start gap-2 py-1.5 text-sm")}>
			<Icon
				aria-hidden
				className={cn(
					"mt-0.5 size-4 shrink-0 text-muted-foreground",
					badgeVariant === "success" && "text-success",
					badgeVariant === "warning" && "text-warning",
				)}
			/>
			<div className="flex min-w-0 flex-1 flex-col break-words">
				<bdi className="font-medium">{row.question}</bdi>
				<bdi className="text-muted-foreground">{reason ?? label}</bdi>
			</div>
		</li>
	);
}

export function CheckList({ checks, onRetry }: CheckListProps) {
	const heading = useId();
	let body;
	if (checks.status === "loading") {
		body = <ListSkeleton />;
	} else if (checks.status === "error") {
		body = <LoadError message={checks.message} onRetry={onRetry} />;
	} else if (checks.data.rows.length === 0) {
		body = (
			<p className={cn(INDENT, "py-1.5 text-sm text-muted-foreground")}>
				No checks about your work here.
			</p>
		);
	} else {
		const { rows, hasMore } = checks.data;
		body = (
			<>
				<Truncated items={rows} render={(row) => <Check key={row.id} row={row} />} />
				{hasMore ? (
					<p className={cn(INDENT, "pb-1 text-xs text-muted-foreground")}>
						Showing the first {rows.length} checks. More are available in Hephaestus.
					</p>
				) : null}
			</>
		);
	}
	return (
		<section aria-labelledby={heading} className="border-t border-border py-1">
			<h3
				id={heading}
				className={cn(INDENT, "pt-2 pb-0.5 text-xs font-semibold text-muted-foreground")}
			>
				Your checks
			</h3>
			{body}
		</section>
	);
}

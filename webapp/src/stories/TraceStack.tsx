import { useSearch } from "@tanstack/react-router";
import { useState } from "react";
import { fn } from "storybook/test";
import { richReviewFixture } from "@/areas/evaluation/traces/lineage-state-fixtures";
import type { TraceDisplay } from "@/areas/evaluation/traces/trace-display";
import type { TraceFilter } from "@/areas/evaluation/traces/trace-filter";
import { TraceLevel, type TraceLevelProps } from "@/areas/evaluation/traces/TraceLevel";
import { CheckFeedbackList } from "@/areas/reviews/runs/admin/CheckFeedbackList";
import { CheckLevel } from "@/areas/reviews/runs/admin/CheckLevel";
import { FeedbackCountLinks } from "@/areas/reviews/runs/admin/FeedbackCountLinks";
import { FeedbackLevel } from "@/areas/reviews/runs/admin/FeedbackLevel";
import { PracticeFeedback } from "@/areas/reviews/runs/admin/PracticeFeedback";
import { ProblemLevel } from "@/areas/reviews/runs/admin/ProblemLevel";
import { levelRecord, recordLevel } from "@/areas/reviews/runs/admin/review-layers";
import { parsePracticeReviewLevels } from "@/areas/reviews/runs/admin/review-levels";
import { ReviewLevel } from "@/areas/reviews/runs/admin/ReviewLevel";
import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import type { RecordRef } from "@/domain/reviews/review-runs";
import { eventLabel } from "@/mocks/fixtures/review-items";
import {
	feedbackDetail,
	problemDetail,
	checkDetail,
	reviewDetail,
} from "@/mocks/fixtures/review-records";

const PATH = { behind: [{ label: "Reviews", depth: 0 }], onClose: fn() };

/**
 * The trace and what opens over it, as the route stacks them: the wide trace, and one record's
 * sheet over it when a step is opened. Records resolve by ID; their links and Escape use the
 * existing URL stack, so a Problem can return to the check it came from.
 */
export function TraceStack(props: Omit<TraceLevelProps, "path" | "onOpen">) {
	const stack = useSearch({
		strict: false,
		select: (search) => parsePracticeReviewLevels(stackInSearch(search.detail)),
	});
	const controls = useDetailStack();
	const [display, setDisplay] = useState<TraceDisplay>(props.display);
	const [filter, setFilter] = useState<TraceFilter>(props.filter);
	const open = (record: RecordRef) => controls.open(recordLevel(record));
	return (
		<DetailDrawerStack stack={stack} onClose={controls.close}>
			{(entry, level) => {
				const path = {
					behind: level.depth === 0 ? PATH.behind : [...PATH.behind, { label: "Trace", depth: 1 }],
					onClose: controls.close,
				};
				if (entry.kind === "trace") {
					return (
						<TraceLevel
							{...props}
							nested={level.nested}
							path={path}
							display={display}
							onDisplayChange={setDisplay}
							filter={filter}
							onFilterChange={setFilter}
							onOpen={open}
						/>
					);
				}
				const record = levelRecord(entry);
				if (record?.kind === "feedback") {
					return (
						<FeedbackLevel
							nested={level.nested}
							path={path}
							feedback={{
								status: "ready",
								feedback:
									richReviewFixture.feedbackById.get(record.id) ?? feedbackDetail(record.id),
							}}
						/>
					);
				}
				if (record?.kind === "problem") {
					return (
						<ProblemLevel
							nested={level.nested}
							path={path}
							problem={{
								status: "ready",
								problem: richReviewFixture.problemsById.get(record.id) ?? problemDetail(record.id),
							}}
						/>
					);
				}
				if (record?.kind === "review") {
					return (
						<ReviewLevel
							workspaceSlug="hephaestus"
							nested={level.nested}
							path={path}
							review={{ status: "ready", review: props.review ?? reviewDetail(record.id) }}
							renderPracticeFeedback={(check) => <PracticeFeedback {...check} />}
							renderFeedbackCounts={(review) => (
								<FeedbackCountLinks workspaceSlug="hephaestus" review={review} />
							)}
							eventLabel={eventLabel}
							cancellation={{ onCancel: fn(), pending: false }}
						/>
					);
				}
				return record?.kind === "check" ? (
					<CheckLevel
						workspaceSlug="demo"
						nested={level.nested}
						path={path}
						check={{
							status: "ready",
							check: richReviewFixture.resultsById.get(record.id) ?? checkDetail(record.id),
						}}
						renderFeedback={(feedback) => <CheckFeedbackList feedback={feedback} />}
						marks={{
							onMark: fn(async () => undefined),
							onRemoveMark: fn(async () => undefined),
							pending: false,
						}}
					/>
				) : null;
			}}
		</DetailDrawerStack>
	);
}

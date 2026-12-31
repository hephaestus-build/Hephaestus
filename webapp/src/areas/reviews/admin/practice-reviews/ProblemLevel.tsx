import { cn } from "cn";
import { EvidenceOrigin } from "@/areas/reviews/vocabulary/evidence-origin";
import { definitionFor } from "@/components/patterns/status/status-def";
import { CitationLocation } from "@/integrations/citations/CitationLocation";

import type { ReviewProblemDetail } from "@/api/types.gen";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Section } from "@/components/patterns/page/Section";
import { SectionStack } from "@/components/patterns/page/SectionStack";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { SEVERITY_DEFS } from "@/components/practice-vocabulary/severity-defs";
import { WrittenByHephaestusNote } from "@/components/practice-vocabulary/WrittenByHephaestusNote";
import { DrawerBody } from "@/components/ui/drawer";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import { citationLocation } from "@/areas/reviews/vocabulary/citation-place";
import { ResultEvidence } from "@/areas/reviews/vocabulary/ResultEvidence";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { ItemReference } from "@/integrations/items/ItemReference";
import { levelFoldKey } from "./level-folds";
import { LevelBodySkeleton } from "./LevelBodySkeleton";
import { SheetSection } from "./RecordSheet";
import { resultLevel } from "./review-levels";
import { ReviewLevelHeader } from "./ReviewLevelHeader";

export interface ProblemLevelProps {
	nested?: boolean;
	path: LevelPath;
	problem: PanelState<{ problem: ReviewProblemDetail }>;
}

/**
 * One problem under a Not met result: what is wrong, where, how bad, the passages that show it and
 * the next step. A mark is an assessment of the whole result, so this sheet offers none: it links to
 * the result, whose sheet does.
 */
export function ProblemLevel({ nested, path, problem: state }: ProblemLevelProps) {
	const detail = state.status === "ready" ? state.problem : undefined;
	const header = (
		<ReviewLevelHeader
			nested={nested}
			path={path}
			kind="problem"
			loading={state.status === "loading"}
			chips={detail && <StatusBadge def={definitionFor(SEVERITY_DEFS, detail.severity)} />}
			title={detail?.summary}
			description={detail && <ItemReference to={detail.item.reference} level="placed" />}
		/>
	);
	if (state.status !== "ready") {
		return (
			<>
				{header}
				<DrawerBody className="pt-2">
					{state.status === "error" ? (
						<QueryErrorAlert
							error={state.error}
							title="We could not load this problem"
							pending={state.pending}
							onRetry={state.onRetry}
						/>
					) : (
						<LevelBodySkeleton />
					)}
				</DrawerBody>
			</>
		);
	}
	const { problem } = state.problem;
	const { sourceKind } = state.problem;
	const location =
		sourceKind === null ? undefined : citationLocation({ ...state.problem, sourceKind });
	return (
		<>
			{header}
			<DrawerBody className="flex flex-col gap-8 pt-2">
				<SectionStack>
					<SheetSection part="what" foldKey={levelFoldKey("problem", "what")}>
						<DescriptionList variant="grid">
							<DescriptionListRow label="Practice">
								<span className="break-words">{state.problem.practiceName}</span>
							</DescriptionListRow>
							{location !== undefined && (
								<DescriptionListRow label="Location">
									<CitationLocation reference={state.problem.item.reference} location={location} />
								</DescriptionListRow>
							)}
							<DescriptionListRow label="Observation">
								{/* One record sheet stands at a time (`single`): its parent takes its place, and Back returns here. */}
								<DetailStackLink
									entry={resultLevel(state.problem.resultId)}
									single
									className="underline-offset-4 hover:underline"
								>
									{state.problem.result.summary ?? state.problem.result.practiceName}
								</DetailStackLink>
							</DescriptionListRow>
						</DescriptionList>
					</SheetSection>
					{!state.problem.evidenceHidden && hasText(problem.explanation) && (
						<Section
							level={3}
							size="lg"
							title="Why this was raised"
							foldKey={levelFoldKey("problem", "why")}
						>
							{/* The review writes its explanation in Markdown. */}
							<div className={cn(UNTRUSTED_MARKDOWN_PROSE, "text-sm")}>
								<UntrustedMarkdown>{problem.explanation}</UntrustedMarkdown>
							</div>
						</Section>
					)}
					{!state.problem.evidenceHidden && (
						<Section
							level={3}
							size="lg"
							title="Evidence"
							foldKey={levelFoldKey("problem", "evidence")}
						>
							<EvidenceOrigin value={state.problem.item.reference}>
								<ResultEvidence citations={problem.citations} />
							</EvidenceOrigin>
						</Section>
					)}
					{!state.problem.evidenceHidden && hasText(problem.nextStep) && (
						<Section
							level={3}
							size="lg"
							title="Next step"
							foldKey={levelFoldKey("problem", "next-step")}
						>
							<div className={cn(UNTRUSTED_MARKDOWN_PROSE, "text-sm")}>
								<UntrustedMarkdown>{problem.nextStep}</UntrustedMarkdown>
							</div>
						</Section>
					)}
				</SectionStack>
				{!state.problem.evidenceHidden &&
					(hasText(problem.explanation) || hasText(problem.nextStep)) && (
						<WrittenByHephaestusNote />
					)}
				{state.problem.evidenceHidden && (
					<p className="text-sm text-muted-foreground">The evidence of this problem is hidden.</p>
				)}
				<p className="text-sm text-muted-foreground">
					A mark applies to the whole observation, not to one problem. Open the observation to mark
					it incorrect or accepted.
				</p>
			</DrawerBody>
		</>
	);
}

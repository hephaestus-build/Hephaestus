import { use, lazy, Suspense, type ReactElement } from "react";

import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { LoadingRegion } from "@/components/ui/loading-region";
import { formatNumber } from "@/lib/numbers";
import {
	BoardEvidenceReaderContext,
	EvidenceReaderContext,
	type BoardResultEvidenceProps,
	type EvidenceLocator,
	type EvidenceState,
	type ResultEvidenceProps,
} from "./readers";

const EvidenceExcerpt = lazy(async () => {
	const module = await import("./EvidenceExcerpt");
	return { default: module.EvidenceExcerpt };
});

function Disclosure({ label, children }: { label: string; children: ReactElement }) {
	return (
		<div className="min-w-0" data-agent-hidden>
			<Collapsible>
				<CollapsibleSummary>{label}</CollapsibleSummary>
				<CollapsibleContent>
					{({ open }) =>
						open && (
							<Suspense
								fallback={
									<LoadingRegion label="Loading evidence…">
										<span>Loading evidence…</span>
									</LoadingRegion>
								}
							>
								{children}
							</Suspense>
						)
					}
				</CollapsibleContent>
			</Collapsible>
		</div>
	);
}

function labelFor(locator: EvidenceLocator) {
	if ("discussion" in locator && locator.discussion === true) {
		return "Show discussion";
	}
	switch (locator.piece) {
		case "PROBLEM":
		case "CITATION": {
			return `Show context for citation ${formatNumber(locator.index + 1)}`;
		}
		case "QUESTION": {
			return `Show context for question ${formatNumber(locator.index + 1)}`;
		}
		case "EXAMPLE": {
			return "Show example in context";
		}
		case "HEADER": {
			return "Show work details";
		}
		case "COMMENT": {
			return "Show feedback text";
		}
	}
}

const unavailable: EvidenceState = { status: "ready", piece: { kind: "UNAVAILABLE" } };

/** Place beside a citation on the signed-in developer’s own result. Opening it checks access again. */
export function ResultEvidence({ resultId, locator }: ResultEvidenceProps) {
	const scope = use(EvidenceReaderContext);
	if (!scope) {
		return null;
	}
	const { workspaceSlug, reader, Reader } = scope;
	const discussion = locator.piece !== "HEADER" &&
		locator.piece !== "COMMENT" &&
		locator.discussion !== true && (
			<ResultEvidence resultId={resultId} locator={{ ...locator, discussion: true }} />
		);
	return (
		<Disclosure
			key={JSON.stringify([workspaceSlug, reader, resultId, locator])}
			label={labelFor(locator)}
		>
			<Reader workspaceSlug={workspaceSlug} reader={reader} request={{ resultId, locator }}>
				{(state) => (
					<EvidenceExcerpt
						state={state.status === "ready" && state.piece.kind === "SECTION" ? unavailable : state}
						discussion={discussion}
					/>
				)}
			</Reader>
		</Disclosure>
	);
}

/** The editor supplies its own session. A workspace read cannot open a board selection. */
export function BoardResultEvidence({
	boardKey,
	reviewId,
	resultId,
	index,
}: BoardResultEvidenceProps) {
	const scope = use(BoardEvidenceReaderContext);
	if (!scope) {
		return null;
	}
	const { workspaceSlug, reader, auth, Reader } = scope;
	return (
		<Disclosure
			key={JSON.stringify([workspaceSlug, reader, boardKey, reviewId, resultId, index])}
			label={`Show board selection ${formatNumber(index + 1)}`}
		>
			<Reader
				workspaceSlug={workspaceSlug}
				reader={reader}
				auth={auth}
				request={{ boardKey, reviewId, resultId, index }}
			>
				{(state) => (
					<EvidenceExcerpt
						state={state.status === "ready" && state.piece.kind !== "SECTION" ? unavailable : state}
					/>
				)}
			</Reader>
		</Disclosure>
	);
}

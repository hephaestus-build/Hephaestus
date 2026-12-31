import { Fragment, useState, type ReactElement, type ReactNode } from "react";
import type {
	WorkDiscussions,
	EvidenceLine,
	WorkChanges,
	WorkFile,
	WorkItem,
	WorkReviewThread,
} from "@/api/types.gen";
import { ArrivalTarget } from "./ArrivalTarget";
import { commentLine, type LineFinding, type LineNotes } from "./scm-conversation";

export interface ScmDetail {
	work: WorkItem;
	body?: string;
	sourceBranch?: string;
	targetBranch?: string;
	changes?: WorkChanges;
	discussions?: WorkDiscussions;
	headSha?: string;
	commitUrl?: string;
}

interface ReviewLineRenderers {
	renderFiles?: (files: WorkChanges["files"], notes: LineNotes) => ReactNode;
	renderDiff?: (diff: {
		text: string;
		lines: WorkFile["lines"];
		notes: LineNotes;
		linkSide: "OLD" | "NEW";
	}) => ReactNode;
}

/**
 * Puts each thread on its line of the shown changes, with the findings of the review.
 * A thread with no such line stays in `unplaced`, in the order that the tool reported.
 */
export function reviewThreads(
	detail: ScmDetail,
	findings: LineFinding[],
	renderThread: (thread: WorkReviewThread, line: EvidenceLine | undefined) => ReactElement,
) {
	const { work, changes } = detail;
	const notes = new Map<EvidenceLine, ReactNode[]>();
	for (const { id, line, note } of findings) {
		notes.set(line, [...(notes.get(line) ?? []), <Fragment key={id}>{note}</Fragment>]);
	}
	const unplaced: ReactElement[] = [];
	const { discussions } = detail;
	for (const thread of discussions?.threads ?? []) {
		if (thread.comments.length === 0) {
			continue;
		}
		const line = work.type === "PULL_REQUEST" ? commentLine(changes, thread) : undefined;
		const discussion = (
			<ArrivalTarget key={thread.id} part="COMMENT" id={thread.id}>
				{renderThread(thread, line)}
			</ArrivalTarget>
		);
		if (line) {
			notes.set(line, [...(notes.get(line) ?? []), discussion]);
		} else {
			unplaced.push(discussion);
		}
	}
	return { notes, unplaced, partial: discussions?.partial === true };
}

export function useReviewLines(
	changes: WorkChanges | undefined,
	renderDiff: ReviewLineRenderers["renderDiff"],
	renderFiles: ReviewLineRenderers["renderFiles"],
	onNavigate?: () => void,
) {
	const [findings, setFindings] = useState<LineFinding[]>([]);
	const displayedChanges = (renderDiff ?? renderFiles) && changes;
	const context = displayedChanges ? { changes: displayedChanges, setFindings, onNavigate } : null;

	return { findings, context };
}

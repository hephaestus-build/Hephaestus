import type { ReactNode } from "react";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import { PracticeLead } from "@/modules/mentoring/conversations/PracticeLead";

export interface PracticeGuideProps {
	/** What Learning has about the practice. Without an entry when it has no such practice. */
	state: PanelState<{ entry?: { summary: string; page?: ReactNode } }>;
	/** A sentence about the practice that leads its guide, such as why it has no standing. */
	note?: string;
}

/** What explains a practice: its summary and its page in Learning. */
export function PracticeGuide({ state, note }: PracticeGuideProps) {
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading this practice…">
				<div className="flex max-w-2xl flex-col gap-2">
					<Skeleton className="h-5 w-full" />
					<Skeleton className="h-5 w-3/4" />
				</div>
			</LoadingRegion>
		);
	}
	if (state.status === "error") {
		return <QueryErrorAlert {...state} title="We could not load this practice" />;
	}
	const { entry } = state;
	if (entry === undefined) {
		return (
			<p className="text-sm text-muted-foreground">
				Learning has no guide for this practice. If you followed a link, check it.
			</p>
		);
	}
	return (
		<div className="flex min-w-0 flex-col gap-4">
			{hasText(note) && <p className="max-w-2xl text-sm">{note}</p>}
			<PracticeLead>{entry.summary}</PracticeLead>
			{entry.page}
		</div>
	);
}

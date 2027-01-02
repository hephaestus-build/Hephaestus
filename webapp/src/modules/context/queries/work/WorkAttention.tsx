import type { ReactElement } from "react";

import { Section } from "@/components/patterns/page/Section";
import { InlineLink } from "@/components/ui/inline-link";
import type { PanelState } from "@/lib/panel-state";

import type { AttentionPart, WorkAttentionData } from "./work-attention";
import { WorkList, type WorkListProps } from "./WorkList";

const SHOW_ALL = {
	reviews: "Show all review requests",
	teamReviews: "Show all review requests to your teams",
	returned: "Show all work with requested changes or failed checks",
	approved: "Show all approved work",
} satisfies Record<AttentionPart, string>;

export interface WorkAttentionProps {
	state: PanelState<{ attention: WorkAttentionData }>;
	itemLink?: WorkListProps["itemLink"];
	/** A tool of the page still runs its first import, so no list can claim that nothing waits. */
	importing?: boolean;
	/** The full list of one part, where this list holds only the first of its work. */
	partLink: (part: AttentionPart) => ReactElement;
}

/** The work that waits for the reader, each row with its reason in the words of its tool. */
export function WorkAttention({
	state,
	itemLink,
	importing = false,
	partLink,
}: WorkAttentionProps) {
	if (state.status !== "ready") {
		return <WorkList state={state} />;
	}
	const { items, more } = state.attention;
	if (items.length === 0) {
		return (
			!importing && <p className="text-sm text-muted-foreground">Nothing needs your attention</p>
		);
	}
	return (
		<Section size="lg" title="Needs your attention">
			<WorkList
				state={{ status: "ready", page: { content: [...items] } }}
				itemLink={itemLink}
				hideTime
			/>
			{more.length > 0 && (
				<div className="flex flex-wrap gap-x-4 gap-y-1 text-sm">
					{more.map((part) => (
						<InlineLink key={part} render={partLink(part)}>
							{SHOW_ALL[part]}
						</InlineLink>
					))}
				</div>
			)}
		</Section>
	);
}

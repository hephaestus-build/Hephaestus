import { ChevronRightIcon } from "lucide-react";

import { cn } from "cn";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { FOCUS_RING } from "@/components/ui/focus";
import type { PanelState } from "@/lib/panel-state";

import { FEEDBACK_STATE_DEFS, type FeedbackState } from "./feedback-state-defs";
import {
	CARD_EDGE,
	type CopyOnlyFeedbackCardEntry,
	isCopyOnly,
	PracticeFeedbackCard,
	type PracticeFeedbackCardEntry,
	type PracticeFeedbackCardProps,
	PracticeFeedbackCardSkeleton,
} from "./PracticeFeedbackCard";

export interface PracticeFeedbackDisclosureProps extends Omit<PracticeFeedbackCardProps, "card"> {
	disclosure: {
		id: string;
		headline: string;
		practice: string;
		workspace?: string;
		state: FeedbackState;
		open: boolean;
		onOpenChange: (open: boolean) => void;
		detail: PanelState<{ card: PracticeFeedbackCardEntry | CopyOnlyFeedbackCardEntry }>;
	};
}

/** One line that opens the card in place, for a list where most feedback stays closed. */
export function PracticeFeedbackDisclosure(props: PracticeFeedbackDisclosureProps) {
	const { disclosure, ...actions } = props;
	const { detail } = disclosure;
	const showsPractice = disclosure.open && detail.status === "ready" && !isCopyOnly(detail.card);
	const context = [showsPractice ? undefined : disclosure.practice, disclosure.workspace]
		.filter(Boolean)
		.join(" · ");
	const state =
		disclosure.state === "new" || detail.status !== "ready" || isCopyOnly(detail.card)
			? disclosure.state
			: detail.card.state;
	return (
		<div id={disclosure.id} className={cn("overflow-hidden", CARD_EDGE, props.className)}>
			<Collapsible open={disclosure.open} onOpenChange={disclosure.onOpenChange}>
				<CollapsibleTrigger
					className={cn(
						"group flex w-full items-center gap-3 p-3.5 text-start text-sm hover:bg-muted/50",
						FOCUS_RING,
						"focus-visible:-outline-offset-2",
					)}
				>
					<ChevronRightIcon
						className="size-4 shrink-0 text-muted-foreground group-aria-expanded:rotate-90"
						aria-hidden
					/>
					<span className="min-w-0 grow">
						<span className="block font-semibold wrap-anywhere">{disclosure.headline}</span>
						{context && <span className="mt-1 block text-xs text-muted-foreground">{context}</span>}
					</span>
					<StatusBadge
						def={FEEDBACK_STATE_DEFS[state]}
						className={FEEDBACK_STATE_DEFS[state].className}
					/>
				</CollapsibleTrigger>
				<CollapsibleContent aria-busy={detail.status === "loading"} className="border-t">
					{detail.status === "loading" && (
						<PracticeFeedbackCardSkeleton className="rounded-none border-0" />
					)}
					{detail.status === "error" && (
						<div className="p-3.5">
							<QueryErrorAlert
								title="We could not open this feedback"
								error={detail.error}
								pending={detail.pending}
								onRetry={detail.onRetry}
							/>
						</div>
					)}
					{detail.status === "ready" && (
						<PracticeFeedbackCard {...actions} card={detail.card} insideDisclosure />
					)}
				</CollapsibleContent>
			</Collapsible>
		</div>
	);
}

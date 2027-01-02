import type { ReactElement, ReactNode } from "react";

import { cn } from "cn";

import type { DisputeAbout } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { REVIEW_READERS_CAN_READ } from "@/domain/reviews/dispute-readers";

import { DISPUTE_ABOUT, DISPUTE_DEFS, type DisputeState } from "./dispute-defs";

export interface DisputeRecordProps {
	/** Absent while nobody has disputed it. */
	state?: DisputeState;
	/** Who disputed it, as the reader sees them: a name, "You", or "Unknown person" after an erasure. */
	author?: string;
	/** What they dispute. */
	about?: DisputeAbout;
	/** What they wrote. Absent if they gave no reason, and after an erasure. */
	note?: string;
	/** The reason that came with the decision. */
	decision?: string;
	/** When it was said or decided, as a rendered time. */
	time?: ReactNode;
	/** Opens the form. Absent where the reader cannot dispute it. */
	onDispute?: () => void;
	/** The id of the question or the claim, which tells one "Dispute" on the page from the next. */
	describedBy?: string;
	/** Takes the dispute back. Absent once it is decided, and for everybody except the author. */
	onWithdraw?: () => void;
	/** While it is being taken back. */
	pending?: boolean;
	/** The form, while the reader writes (`FeedbackResponseForm`). It takes the place of the button. */
	children?: ReactElement;
}

/** The form and the card take the whole line also in a row, such as beside the link of a Check. */
const FULL_WIDTH = "w-full min-w-0";

/**
 * The dispute about a Check or a Finding: the way to dispute it, and then where the dispute
 * stands. A dispute changes nothing by itself, so the open state says that the record still counts.
 */
export function DisputeRecord({
	state,
	author = "You",
	about,
	note,
	decision,
	time,
	onDispute,
	describedBy,
	onWithdraw,
	pending = false,
	children,
}: DisputeRecordProps) {
	if (state === undefined) {
		if (children !== undefined) {
			return (
				<div className={cn(FULL_WIDTH, "flex flex-col gap-2")}>
					{children}
					<p className="text-xs text-muted-foreground">{REVIEW_READERS_CAN_READ}</p>
				</div>
			);
		}
		return (
			onDispute && (
				<Button variant="quiet" size="xs" aria-describedby={describedBy} onClick={onDispute}>
					Dispute
				</Button>
			)
		);
	}
	const def = definitionFor(DISPUTE_DEFS, state);
	return (
		<div
			className={cn(FULL_WIDTH, "flex flex-col gap-1.5 rounded-lg bg-sidebar px-3 py-2.5 text-sm")}
		>
			<div className="flex flex-wrap items-center gap-x-2 gap-y-1">
				<span className="font-medium">Dispute</span>
				<StatusBadge def={def} />
				{time !== undefined && <span className="text-xs text-muted-foreground">{time}</span>}
			</div>
			<p className="text-xs text-muted-foreground">{def.description}</p>
			{note === undefined && about !== undefined && (
				<p>
					{author} disputed {DISPUTE_ABOUT[about]}.
				</p>
			)}
			{note !== undefined && (
				<p>
					<span className="text-muted-foreground">
						{about === undefined
							? `${author} wrote: `
							: `${author} disputed ${DISPUTE_ABOUT[about]}: `}
					</span>
					{note}
				</p>
			)}
			{decision !== undefined && (
				<p>
					<span className="text-muted-foreground">Decision: </span>
					{decision}
				</p>
			)}
			{onWithdraw !== undefined && (
				<Button
					variant="outline"
					size="sm"
					className="self-start"
					pending={pending}
					onClick={onWithdraw}
				>
					Take back
				</Button>
			)}
		</div>
	);
}

import type { ReactElement, ReactNode } from "react";

import { cn } from "cn";

import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";

import {
	DISAGREEMENT_ABOUT,
	DISAGREEMENT_DEFS,
	type DisagreementAbout,
	type DisagreementState,
} from "./disagreement-defs";

export interface DisagreementProps {
	/** Absent while nobody has disagreed. */
	state?: DisagreementState;
	/** Who disagreed, as the reader sees them: a name, or "You". */
	author?: string;
	/** What they disagree with. */
	about?: DisagreementAbout;
	/** What they wrote. Whoever can read the Check or the Finding can read it. */
	note?: string;
	/** The reason that came with the decision. */
	decision?: string;
	/** When it was said or decided, as a rendered time. */
	time?: ReactNode;
	/** Opens the form. Absent where the reader cannot disagree. */
	onDisagree?: () => void;
	/** The form, while the reader writes (`FeedbackResponseForm`). It takes the place of the button. */
	children?: ReactElement;
}

/** The form and the card take the whole line also in a row, such as beside the link of a Check. */
const FULL_WIDTH = "w-full min-w-0";

/**
 * A disagreement with a Check or a Finding: the way to disagree, and then where the disagreement
 * stands. A disagreement changes nothing by itself, so the open state says that the record still counts.
 */
export function Disagreement({
	state,
	author = "You",
	about,
	note,
	decision,
	time,
	onDisagree,
	children,
}: DisagreementProps) {
	if (state === undefined) {
		if (children !== undefined) {
			return (
				<div className={cn(FULL_WIDTH, "flex flex-col gap-2")}>
					{children}
					<p className="text-xs text-muted-foreground">
						Everyone who can read this work can read what you write here.
					</p>
				</div>
			);
		}
		return (
			onDisagree && (
				<Button variant="outline" size="sm" className="self-start" onClick={onDisagree}>
					I disagree
				</Button>
			)
		);
	}
	const def = definitionFor(DISAGREEMENT_DEFS, state);
	return (
		<div className={cn(FULL_WIDTH, "flex flex-col gap-1.5 rounded-lg border p-3 text-sm")}>
			<div className="flex flex-wrap items-center gap-x-2 gap-y-1">
				<span className="font-medium">Disagreement</span>
				<StatusBadge def={def} />
				{time !== undefined && <span className="text-xs text-muted-foreground">{time}</span>}
			</div>
			<p className="text-muted-foreground">{def.description}</p>
			{note !== undefined && (
				<p>
					<span className="text-muted-foreground">
						{about === undefined
							? `${author} wrote: `
							: `${author} disagreed with ${DISAGREEMENT_ABOUT[about]}: `}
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
		</div>
	);
}

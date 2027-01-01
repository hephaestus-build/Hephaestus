import type { ReactNode } from "react";

import { cn } from "cn";
import type { Glyph } from "@/components/patterns/status/status-def";

export interface LevelFact {
	/**
	 * What the value is: "People", "Last activity". A narrow header prints it before the value. A wide
	 * one keeps it for a screen reader and as a hint.
	 */
	label: string;
	/** The fact in words that read without the label: "12 people", not "12". */
	value: ReactNode;
	/** Stands before the value on a wide header. Leave it out when the value starts with a mark. */
	icon?: Glyph;
}

/** At most three. A place can be empty, so a record without one of its facts leaves no gap. */
export type LevelFactList = readonly [
	(LevelFact | undefined)?,
	(LevelFact | undefined)?,
	(LevelFact | undefined)?,
];

export interface LevelFactsProps {
	facts: LevelFactList;
	/** The facts are about a person or their work, so the page tools do not read them (ADR 0170). */
	personal?: boolean;
	className?: string;
}

/**
 * The facts that decide, under the name of a record: at most three.
 *
 * **Use it** through the `facts` of `LevelHeader`, or under a `PageHeader` for the same record as a page.
 * **Not for** more than three facts or a fact that needs a sentence: use `DescriptionList` in the body. Not for the small facts of a list row: use `MetaRow`.
 *
 * On a wide header they stand on one line with a dot between them. On a narrow one each takes a line with
 * its label in front. Write the value so that it reads without its label: "12 people", not "12". A place
 * can be empty, so a record without one fact leaves no gap.
 */
export function LevelFacts({ facts, personal = false, className }: LevelFactsProps) {
	const present = facts.filter((fact) => fact !== undefined);
	if (present.length === 0) {
		return null;
	}
	return (
		<dl
			data-agent-hidden={personal ? "" : undefined}
			className={cn(
				"grid min-w-0 grid-cols-[auto_minmax(0,1fr)] gap-x-3 gap-y-1 text-sm text-muted-foreground",
				// A dot at the start of a line stands outside the list, where the list cuts it off.
				"@xl:-ms-1 @xl:flex @xl:flex-wrap @xl:items-center @xl:gap-x-4 @xl:overflow-x-clip @xl:ps-1",
				className,
			)}
		>
			{present.map(({ label, value, icon: Icon }) => (
				<div
					key={label}
					title={label}
					className="contents @xl:relative @xl:-ms-4 @xl:flex @xl:min-w-0 @xl:items-center @xl:ps-4 @xl:before:absolute @xl:before:start-1.5 @xl:before:content-['·']"
				>
					<dt className="@xl:sr-only">{label}</dt>
					<dd className="flex min-w-0 items-center gap-1.5">
						{Icon && <Icon aria-hidden className="hidden size-3.5 shrink-0 @xl:block" />}
						{value}
					</dd>
				</div>
			))}
		</dl>
	);
}

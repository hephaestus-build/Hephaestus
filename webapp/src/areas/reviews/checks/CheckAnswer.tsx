import { CheckIcon } from "lucide-react";

import { StatusBadge } from "@/components/patterns/status/StatusBadge";

import { type AnswerOption, type CheckResult, resultDef } from "./check-answer";

export interface CheckAnswerProps {
	result: CheckResult;
	/** How a measurement was taken, said below the value. */
	method?: string;
}

/**
 * What one Check says, in the form of its criterion: a decision, a level of a rubric, a category or a
 * measured value. "Does not apply" and "Could not determine" are drawn as outlines, apart from every
 * answer, with what was missing.
 */
export function CheckAnswer({ result, method }: CheckAnswerProps) {
	const note = result.status === "INCONCLUSIVE" ? result.missing : method;
	return (
		<div className="flex min-w-0 flex-col items-start gap-1">
			<StatusBadge def={resultDef(result)} wrap />
			{note !== undefined && <p className="text-xs text-muted-foreground">{note}</p>}
		</div>
	);
}

export interface AnswerOptionsProps {
	/** The options of the criterion: the levels of a rubric from best to weakest, or the categories. */
	options: readonly AnswerOption[];
	/** The option that this Check chose. Absent where the list only explains the criterion. */
	chosen?: string;
	/** A rubric has an order, so its levels are a numbered list for a screen reader. */
	ordered?: boolean;
}

/** Each option with what the work shows at it, so a reader can hold the answer against its description. */
export function AnswerOptions({ options, chosen, ordered = false }: AnswerOptionsProps) {
	const List = ordered ? "ol" : "ul";
	return (
		<List className="flex flex-col divide-y rounded-lg border text-sm">
			{options.map(({ key, label, anchor }) => (
				<li
					key={key}
					data-chosen={key === chosen ? "" : undefined}
					className="grid grid-cols-[1rem_1fr] gap-x-2 px-3 py-2 data-chosen:bg-muted"
				>
					{key === chosen ? <CheckIcon aria-hidden className="mt-0.5 size-4" /> : <span />}
					<div className="min-w-0">
						{key === chosen && <span className="sr-only">The answer for this work: </span>}
						<span className="font-medium">{label}</span>
						{anchor !== undefined && <p className="text-muted-foreground">{anchor}</p>}
					</div>
				</li>
			))}
		</List>
	);
}

import { cn } from "cn";

import { ShareBar } from "@/components/patterns/metrics/ShareBar";
import { statusToneClass } from "@/components/patterns/status/status-def";
import { formatNumber } from "@/lib/numbers";

import { type AnswerOption, optionDef } from "./check-answer";

/** How many Checks chose one option. */
export interface AnswerCount extends AnswerOption {
	count: number;
}

export interface AnswerCountsProps {
	/** The answers, in the order of the question's options. */
	answers: readonly AnswerCount[];
	/** The list's accessible name: which question the answers are of. */
	label: string;
}

const INTERPRETATION_FILL = { STRENGTH: "bg-success", PROBLEM: "bg-warning" } as const;

// The cool chart colours first: they stay apart from the two interpretation colours beside them.
const PLAIN_FILLS = ["bg-chart-3", "bg-chart-5", "bg-chart-2", "bg-chart-1", "bg-chart-4"];

/**
 * Each answer with its count. An option with an interpretation takes its colour and its icon.
 * Every other option takes a colour that only tells it apart. Beyond those colours there is no bar.
 */
export function AnswerCounts({ answers, label }: AnswerCountsProps) {
	const plain = answers.filter(({ interpretation }) => interpretation === undefined);
	if (plain.length > PLAIN_FILLS.length) {
		return (
			<ul
				aria-label={label}
				className="flex flex-wrap gap-x-4 gap-y-1 text-xs text-muted-foreground"
			>
				{answers.map(({ key, label: name, count }) => (
					<li key={key}>
						<span className="font-medium text-foreground tabular-nums">{formatNumber(count)}</span>{" "}
						{name}
					</li>
				))}
			</ul>
		);
	}
	return (
		<ShareBar
			label={label}
			parts={answers.map((answer) => {
				const { icon: Icon, badgeVariant } = optionDef(answer);
				return {
					key: answer.key,
					label: answer.label,
					value: answer.count,
					fill:
						answer.interpretation === undefined
							? (PLAIN_FILLS[plain.indexOf(answer)] ?? "bg-muted-foreground")
							: INTERPRETATION_FILL[answer.interpretation],
					icon:
						answer.interpretation === undefined ? undefined : (
							<Icon
								aria-hidden
								className={cn("size-3.5 shrink-0", statusToneClass(badgeVariant))}
							/>
						),
				};
			})}
		/>
	);
}

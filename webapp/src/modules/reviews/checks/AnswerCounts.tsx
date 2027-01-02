import { cn } from "cn";

import { ShareBar } from "@/components/patterns/metrics/ShareBar";
import { definitionFor, statusToneClass } from "@/components/patterns/status/status-def";
import { formatNumber } from "@/lib/numbers";

import { type AnswerOption, optionDef } from "@/domain/reviews/check-answer";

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

const INTERPRETATION_FILL = {
	MET: "bg-success",
	PARTLY_MET: "bg-warning/40",
	NOT_MET: "bg-warning",
} as const;

/** An option without an interpretation says nothing about the work, so it has no colour. */
const PLAIN_FILL = "bg-muted-foreground/40";

/** `ShareBar` holds up to five parts. */
const MOST_PARTS = 5;

/**
 * Each answer with its count, and with the icon that its badge has. A colour comes only from the
 * interpretation of an option. The bar shows how much of the answers meets what the question expects,
 * so a question without an interpretation has the counts and no bar.
 */
export function AnswerCounts({ answers, label }: AnswerCountsProps) {
	if (
		answers.length > MOST_PARTS ||
		answers.every(({ interpretation }) => interpretation === undefined)
	) {
		return (
			<ul aria-label={label} className="flex flex-wrap gap-x-4 gap-y-1 text-xs">
				{answers.map((answer) => (
					<li key={answer.key} className="flex min-w-0 items-center gap-1.5 text-muted-foreground">
						<OptionIcon option={answer} />
						<span>
							<span className="font-medium text-foreground tabular-nums">
								{formatNumber(answer.count)}
							</span>{" "}
							{answer.label}
						</span>
					</li>
				))}
			</ul>
		);
	}
	return (
		<ShareBar
			label={label}
			parts={answers.map((answer) => ({
				key: answer.key,
				label: answer.label,
				value: answer.count,
				fill:
					answer.interpretation === undefined
						? PLAIN_FILL
						: definitionFor(INTERPRETATION_FILL, answer.interpretation, PLAIN_FILL),
				icon: <OptionIcon option={answer} />,
			}))}
		/>
	);
}

/** The icon of the badge of an option, in its tone. */
function OptionIcon({ option }: { option: AnswerOption }) {
	const { icon: Icon, badgeVariant } = optionDef(option);
	return <Icon aria-hidden className={cn("size-3.5 shrink-0", statusToneClass(badgeVariant))} />;
}

import { cn } from "cn";
import { ThumbsUpIcon, WrenchIcon } from "lucide-react";
import type { ComponentProps, ReactElement } from "react";

import { definitionFor } from "@/components/patterns/status/status-def";
import { InlineLink } from "@/components/ui/inline-link";
import { formatNumber } from "@/lib/numbers";

import type { Criterion, CriterionOption, PictureFinding, SubjectKind } from "./picture";
import { NO_READING_FILLS, READING_DEFS } from "./picture-defs";

export type Level = 2 | 3 | 4 | 5;
export const BELOW: Record<Level, Level> = { 2: 3, 3: 4, 4: 5, 5: 5 };
export function Heading({ level, ...props }: { level: Level } & ComponentProps<"h2">) {
	const Tag = `h${level}` as const;
	return <Tag {...props} />;
}

/** The kinds of subject that are the piece of work itself, so a Review has one of them. */
export const WHOLE: ReadonlySet<SubjectKind> = new Set([
	"PULL_REQUEST",
	"ISSUE",
	"DOCUMENT",
	"DESIGN",
]);

export function basisText(basis: Criterion["basis"]) {
	if (basis.kind === "WORK") {
		return "A requirement of the work itself, such as a condition that its issue sets.";
	}
	return basis.kind === "PRACTICE" ? (
		<>
			The practice “{basis.name}”: {basis.text}
		</>
	) : (
		<>
			“{basis.text}” · {basis.source}
		</>
	);
}

/** One possible answer: its name, what one can observe when it is right, and how it reads. */
export function OptionLine({ option }: { option: CriterionOption }) {
	const reading = option.readsAs && definitionFor(READING_DEFS, option.readsAs, undefined);
	return (
		<>
			<span className="font-medium text-foreground">{option.label}</span>: {option.anchor}
			{reading && (
				<span className="ms-1 inline-flex items-center gap-1 whitespace-nowrap">
					<reading.icon aria-hidden className={cn("size-3", reading.tone)} />
					{reading.label}
				</span>
			)}
		</>
	);
}

/** One fill for each option: the reading gives the colour, and the place among its reading the strength. */
export function optionParts(
	options: readonly CriterionOption[],
	answers: Readonly<Record<string, number>>,
) {
	const seen = new Map<string, number>();
	return options.map((option) => {
		const reading = option.readsAs ?? "NONE";
		const place = seen.get(reading) ?? 0;
		seen.set(reading, place + 1);
		const def = option.readsAs && definitionFor(READING_DEFS, option.readsAs, undefined);
		const fills = def?.fills ?? NO_READING_FILLS;
		return {
			key: option.key,
			label: option.label,
			value: answers[option.key] ?? 0,
			fill: fills[Math.min(place, fills.length - 1)] ?? "bg-muted-foreground",
			icon: def && <def.icon aria-hidden className={cn("size-3 shrink-0", def.tone)} />,
		};
	});
}

const FINDING_KINDS = {
	STRENGTH: { label: "Strength", icon: ThumbsUpIcon, tone: "text-success" },
	PROBLEM: { label: "Problem", icon: WrenchIcon, tone: "text-warning" },
} as const;

type ListedFinding = Pick<PictureFinding, "id" | "kind" | "statement"> & { explains?: number };

export function FindingList<Finding extends ListedFinding>({
	findings,
	findingLink,
	empty,
}: {
	findings: readonly Finding[];
	findingLink?: (finding: Finding) => ReactElement | undefined;
	/** The sentence in place of the list when it has no Finding. */
	empty: string;
}) {
	if (findings.length === 0) {
		return <p className="text-sm text-muted-foreground">{empty}</p>;
	}
	return (
		<ul className="space-y-2">
			{findings.map((finding) => {
				const kind = definitionFor(FINDING_KINDS, finding.kind, undefined);
				return (
					<li key={finding.id} className="space-y-1 rounded-lg border bg-card p-3 text-sm">
						{kind && (
							<p className="flex items-center gap-1 text-xs text-muted-foreground">
								<kind.icon aria-hidden className={cn("size-3.5", kind.tone)} />
								{kind.label}
							</p>
						)}
						<p className="font-medium">
							<InlineLink tone="inherit" render={findingLink?.(finding)}>
								{finding.statement}
							</InlineLink>
						</p>
						{finding.explains !== undefined && (
							<p className="text-xs text-muted-foreground">
								{finding.explains === 0 && "Explains no answer"}
								{finding.explains === 1 && "Explains 1 answer"}
								{finding.explains > 1 && `Explains ${formatNumber(finding.explains)} answers`}
							</p>
						)}
					</li>
				);
			})}
		</ul>
	);
}

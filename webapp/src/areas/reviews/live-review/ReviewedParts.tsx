import { cn } from "cn";
import { definitionFor, statusToneClass } from "@/components/patterns/status/status-def";
import { problemCount } from "@/components/practice-vocabulary/outcome-defs";
import { Button } from "@/components/ui/button";
import { formatNumber } from "@/lib/numbers";
import { problemsOn, type LiveReviewData, type Selection } from "./live-review";
import { COVERAGE_DEFS } from "./live-review-defs";

export interface ReviewedPartsProps {
	review: Pick<LiveReviewData, "parts" | "checks">;
	selected?: Selection;
	onSelect: (selection?: Selection) => void;
}

/** Each part of the work: what the review read of it, and the problems it holds. */
export function ReviewedParts({ review, selected, onSelect }: ReviewedPartsProps) {
	const read = review.parts.filter((part) => part.coverage === "read").length;
	return (
		<div className="grid min-w-0 gap-2">
			<p className="text-sm text-muted-foreground">
				{formatNumber(read)} of {formatNumber(review.parts.length)} read in full
			</p>
			<ul className="grid min-w-0 divide-y rounded-lg border">
				{review.parts.map((part) => {
					const def = definitionFor(COVERAGE_DEFS, part.coverage);
					const Icon = def.icon;
					const problems = problemsOn(review, part.id).length;
					const current = selected?.kind === "part" && selected.id === part.id;
					return (
						<li
							key={part.id}
							className={cn(
								"grid min-w-0 gap-0.5 px-3 py-2 text-sm",
								current && "bg-highlight-wash",
							)}
						>
							<div className="flex min-w-0 items-center gap-2">
								<Icon
									aria-hidden
									className={cn("size-4 shrink-0", statusToneClass(def.badgeVariant))}
								/>
								<Button
									variant="ghost"
									size="inline"
									className="min-w-0 shrink justify-start text-start font-mono text-xs"
									onClick={() => onSelect(current ? undefined : { kind: "part", id: part.id })}
								>
									<bdi className="min-w-0 wrap-anywhere">{part.label}</bdi>
								</Button>
								<span className="ms-auto flex shrink-0 items-center gap-2 text-xs tabular-nums">
									{problems > 0 && <span className="font-medium">{problemCount(problems)}</span>}
									{part.added !== undefined && (
										<span className="text-muted-foreground">
											<span className="sr-only">Lines added </span>+{formatNumber(part.added)}
										</span>
									)}
									{part.removed !== undefined && (
										<span className="text-muted-foreground">
											<span className="sr-only">Lines removed </span>−{formatNumber(part.removed)}
										</span>
									)}
								</span>
							</div>
							{part.coverage !== "read" && (
								<p className="ps-6 text-xs text-muted-foreground">
									{def.label}
									{part.reason !== undefined && <> · {part.reason}</>}
								</p>
							)}
						</li>
					);
				})}
			</ul>
		</div>
	);
}

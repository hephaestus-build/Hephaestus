import type { ReviewCost, ReviewStep } from "@/api/types.gen";
import type { Call } from "@/areas/reviews/admin/practice-reviews/review-call-types";
import { reviewDuration } from "@/areas/reviews/admin/practice-reviews/review-steps";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Table,
	TableHeader,
	TableHead,
	TableBody,
	TableCell,
	TableRow,
} from "@/components/ui/table";
import { formatCostUsd } from "@/lib/money";
import { formatNumber } from "@/lib/numbers";

interface Reading {
	id: string;
	practices: string[];
	start: number;
	end?: number;
	wait?: number;
	attempt?: number;
	failed: boolean;
	inputTokens?: number;
	cachedTokens?: number;
	outputTokens?: number;
	cost?: ReviewCost;
}

function measuredCall(call: Call, now: number, workflows: Map<string, string[]>): Reading {
	const asked = Date.parse(call.askedAt);
	const start = call.startedAt === undefined ? undefined : Date.parse(call.startedAt);
	const stop = call.endedAt === undefined ? undefined : Date.parse(call.endedAt);
	const end = call.status === "RUNNING" ? now : stop;
	const waitEnd = start ?? end;
	return {
		...call,
		practices:
			call.practiceSlugs !== undefined && call.practiceSlugs.length > 0
				? call.practiceSlugs
				: (workflows.get(call.parent ?? "") ?? []),
		start: asked,
		end,
		wait: waitEnd === undefined ? undefined : Math.max(0, waitEnd - asked),
		failed: call.status === "FAILED",
	};
}

function measuredStep(step: ReviewStep, now: number): Reading {
	return {
		id: step.id,
		practices: step.practice === null ? [] : [step.practice.name],
		start: step.startedAt.getTime(),
		end: step.state === "RUNNING" ? now : step.endedAt?.getTime(),
		attempt: step.attempt,
		failed: step.state === "FAILED",
	};
}

function total(rows: Reading[], key: "inputTokens" | "cachedTokens" | "outputTokens" | "wait") {
	let value = 0;
	for (const row of rows) {
		const count = row[key];
		if (count === undefined) {
			return "—";
		}
		value += count;
	}
	return key === "wait" ? reviewDuration(value) : formatNumber(value);
}
function highestCallCost(rows: Reading[]) {
	let amount = 0;
	for (const { cost } of rows) {
		if (cost?.priced !== true || cost.costUsd === null) {
			return "—";
		}
		amount = Math.max(amount, Number(cost.costUsd));
	}
	const price = formatCostUsd(amount);
	return rows.some((row) => row.cost?.includesUpperBound === true) ? `Up to ${price}` : price;
}
function elapsed(rows: Reading[]) {
	const ends = rows.flatMap((row) => (row.end === undefined ? [] : [row.end]));
	if (ends.length !== rows.length) {
		return "—";
	}
	return reviewDuration(Math.max(0, Math.max(...ends) - Math.min(...rows.map((row) => row.start))));
}

// A call that checks several practices belongs in a shared row. Assigning its full cost to each
// practice would count the same model use more than once.
export function ReviewBreakdown({
	calls,
	steps,
	practiceNames,
	now,
	onSelect,
}: {
	calls?: readonly Call[];
	steps?: readonly ReviewStep[];
	practiceNames?: Readonly<Record<string, string>>;
	now: number;
	onSelect: (id: string) => void;
}) {
	const agents = calls?.filter((call) => call.kind === "AGENT") ?? [];
	const workflows = new Map<string, string[]>();
	for (const call of calls ?? []) {
		if ("workflow" in call.asked) {
			workflows.set(call.id, call.asked.practices);
		}
	}
	const rows =
		agents.length > 0
			? agents.map((call) => measuredCall(call, now, workflows))
			: (steps ?? [])
					.filter((step) => step.kind === "AGENT")
					.map((step) => measuredStep(step, now));
	if (!rows.some((row) => row.practices.length > 0)) {
		return null;
	}
	const groups = new Map<string, Reading[]>();
	for (const row of rows) {
		const key = JSON.stringify([...row.practices].sort());
		const group = groups.get(key) ?? [];
		group.push(row);
		groups.set(key, group);
	}
	const prices = rows.some((row) => row.cost != null);
	const tokens = rows.some(
		(row) => row.inputTokens !== undefined || row.outputTokens !== undefined,
	);
	return (
		<Table aria-label="Agent calls by practice">
			<TableHeader>
				<TableRow>
					<TableHead scope="col">Practice</TableHead>
					<TableHead scope="col" numeric>
						Calls
					</TableHead>
					<TableHead scope="col" numeric>
						Failed
					</TableHead>
					<TableHead scope="col" numeric>
						Attempts
					</TableHead>
					<TableHead scope="col" numeric>
						Elapsed
					</TableHead>
					{agents.length > 0 && (
						<TableHead scope="col" numeric>
							Total wait
						</TableHead>
					)}
					{tokens && (
						<>
							<TableHead scope="col" numeric>
								Input tokens
							</TableHead>
							<TableHead scope="col" numeric>
								Cached
							</TableHead>
							<TableHead scope="col" numeric>
								Output tokens
							</TableHead>
						</>
					)}
					{prices && (
						<TableHead scope="col" numeric>
							Highest call cost
						</TableHead>
					)}
				</TableRow>
			</TableHeader>
			<TableBody>
				{[...groups].map(([key, group]) => {
					const first = group[0];
					if (!first) {
						return null;
					}
					const failed = group.filter((row) => row.failed);
					const attempts = new Set(group.map((row) => row.attempt));
					const label = first.practices.map((slug) => practiceNames?.[slug] ?? slug).join(", ");
					return (
						<TableRow key={key}>
							<TableHead variant="body" scope="row" className="whitespace-normal">
								<InlineLink onClick={() => onSelect(failed[0]?.id ?? first.id)}>
									{label || "Other calls"}
								</InlineLink>
							</TableHead>
							<TableCell numeric>{formatNumber(group.length)}</TableCell>
							<TableCell numeric>{formatNumber(failed.length)}</TableCell>
							<TableCell numeric>
								{attempts.has(undefined) ? "—" : formatNumber(attempts.size)}
							</TableCell>
							<TableCell numeric>{elapsed(group)}</TableCell>
							{agents.length > 0 && <TableCell numeric>{total(group, "wait")}</TableCell>}
							{tokens && (
								<>
									<TableCell numeric>{total(group, "inputTokens")}</TableCell>
									<TableCell numeric>{total(group, "cachedTokens")}</TableCell>
									<TableCell numeric>{total(group, "outputTokens")}</TableCell>
								</>
							)}
							{prices && <TableCell numeric>{highestCallCost(group)}</TableCell>}
						</TableRow>
					);
				})}
			</TableBody>
		</Table>
	);
}

import type { ReviewCall } from "@/api/types.gen";
import { reviewDuration } from "@/areas/reviews/admin/practice-reviews/review-calls";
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

function measuredCall(call: ReviewCall, now: number, byId: ReadonlyMap<string, ReviewCall>) {
	const asked = call.askedAt.getTime();
	const end = call.endedAt?.getTime() ?? (call.state === "RUNNING" ? now : undefined);
	const waitEnd = call.startedAt?.getTime() ?? end;
	let current: ReviewCall | undefined = call;
	const visited = new Set<string>();
	while (
		current &&
		current.practiceSlugs.length === 0 &&
		current.parentId !== null &&
		!visited.has(current.id)
	) {
		visited.add(current.id);
		current = byId.get(current.parentId);
	}
	const parent = call.parentId === null ? undefined : byId.get(call.parentId);
	const charge = call.cost === null && parent?.kind === "WORKFLOW" ? parent : call;
	return {
		...call,
		charge,
		practices: current?.practiceSlugs ?? [],
		start: asked,
		end,
		wait: waitEnd === undefined ? undefined : Math.max(0, waitEnd - asked),
		failed: call.state === "FAILED",
	};
}
type Reading = ReturnType<typeof measuredCall>;

function total(rows: Reading[], key: "inputTokens" | "cachedTokens" | "outputTokens" | "wait") {
	let value = 0;
	for (const row of rows) {
		const count = row[key];
		if (count == null) {
			return "—";
		}
		value += count;
	}
	return key === "wait" ? reviewDuration(value) : formatNumber(value);
}
// The journal bills a workflow for its direct agents. Standalone agents carry their own price.
function groupCost(rows: Reading[]) {
	const charges = new Map(rows.map(({ charge }) => [charge.id, charge]));
	let amount = 0;
	let bound = false;
	for (const { cost, modelCalls } of charges.values()) {
		if (cost === null && modelCalls === 0) {
			continue;
		}
		if (cost?.priced !== true || cost.costUsd === null) {
			return "—";
		}
		amount += Number(cost.costUsd);
		bound ||= cost.includesUpperBound;
	}
	const price = formatCostUsd(amount);
	return bound ? `Up to ${price}` : price;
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
	practiceNames,
	now,
	onSelect,
}: {
	calls: readonly ReviewCall[];
	practiceNames?: Readonly<Record<string, string>>;
	now: number;
	onSelect: (id: string) => void;
}) {
	const byId = new Map(calls.map((call) => [call.id, call]));
	const rows = calls
		.filter((call) => call.kind === "AGENT")
		.map((call) => measuredCall(call, now, byId));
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
	const prices = rows.some((row) => row.charge.cost !== null);
	const tokens = rows.some(
		(row) => row.inputTokens !== null || row.outputTokens !== null || row.cachedTokens !== null,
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

					<TableHead scope="col" numeric>
						Total wait
					</TableHead>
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
							Cost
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
								{attempts.has(null) ? "—" : formatNumber(attempts.size)}
							</TableCell>
							<TableCell numeric>{elapsed(group)}</TableCell>
							<TableCell numeric>{total(group, "wait")}</TableCell>
							{tokens && (
								<>
									<TableCell numeric>{total(group, "inputTokens")}</TableCell>
									<TableCell numeric>{total(group, "cachedTokens")}</TableCell>
									<TableCell numeric>{total(group, "outputTokens")}</TableCell>
								</>
							)}
							{prices && <TableCell numeric>{groupCost(group)}</TableCell>}
						</TableRow>
					);
				})}
			</TableBody>
		</Table>
	);
}

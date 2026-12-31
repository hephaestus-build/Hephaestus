import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";

import type { TestSide } from "./workflow-tests";

/** The outcome of one test, or why there is none. */
export function TestOutcome({ side }: { side?: TestSide }) {
	if (side === undefined) {
		return <span className="text-muted-foreground">Not run</span>;
	}
	if (side.running) {
		return <span className="text-muted-foreground">Running…</span>;
	}
	if (side.outcome === undefined) {
		return <span className="text-muted-foreground">No result</span>;
	}
	return (
		<span className="inline-flex flex-wrap items-center gap-2">
			<StatusBadge def={definitionFor(OUTCOME_DEFS, side.outcome)} />
			{side.incomplete && <span className="text-xs text-muted-foreground">Did not finish</span>}
		</span>
	);
}

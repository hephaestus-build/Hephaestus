import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge, type StatusBadgeProps } from "@/components/patterns/status/StatusBadge";
import {
	UNKNOWN_DATA_HANDLING_DEF,
	DATA_HANDLING_DEFS,
	type DataHandlingTier,
} from "./data-handling-defs";

export interface DataHandlingBadgeProps extends Omit<StatusBadgeProps, "def"> {
	tier: DataHandlingTier;
}

/**
 * The badge for where a model processes data: In-house, Cloud or Not declared.
 *
 * **Use it** in each model table, picker and assignment row, so a model reads the same in each place.
 * **Not for** another status: use `StatusBadge` with the entry of its own registry.
 *
 * The two declared tiers share one neutral tone, because neither is a warning, and the icon tells them
 * apart. Only Not declared has the warning tone, because an admin has to act on it.
 */
export function DataHandlingBadge({ tier, ...props }: DataHandlingBadgeProps) {
	return (
		<StatusBadge
			def={definitionFor(DATA_HANDLING_DEFS, tier, UNKNOWN_DATA_HANDLING_DEF)}
			{...props}
		/>
	);
}

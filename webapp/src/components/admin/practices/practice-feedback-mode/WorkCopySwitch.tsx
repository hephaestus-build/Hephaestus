import { useId } from "react";

import { Switch } from "@/components/ui/switch";

export interface WorkCopySwitchProps {
	/** Names the switch for the scope that it changes, such as the practice. */
	label: string;
	/**
	 * What a change saves, in one sentence. A change saves at once, so only the person makes it
	 * (ADR 0170 decision 3).
	 */
	confirm: string;
	checked: boolean;
	/** Why a wider scope keeps the switch off. The switch shows off and cannot change. */
	lockedBecause?: string | null;
	/**
	 * Set on a scope that follows an inherited mode. Changing the switch there also saves today's mode
	 * as the scope's own, and this sentence says so.
	 */
	alsoSets?: string | null;
	pending?: boolean;
	onChange: (enabled: boolean) => void;
}

/**
 * Whether Hephaestus may post a copy of its feedback on the work itself. Results, practice pages and
 * conversations do not depend on it. A group or practice can turn it off for itself, and cannot turn
 * on what the workspace turned off.
 */
export function WorkCopySwitch({
	label,
	confirm,
	checked,
	lockedBecause = null,
	alsoSets = null,
	pending = false,
	onChange,
}: WorkCopySwitchProps) {
	const noteId = useId();
	const alsoSetsId = useId();
	const locked = lockedBecause !== null;
	const showsAlsoSets = alsoSets !== null && !locked;
	let describedBy: string | undefined;
	if (locked) {
		describedBy = noteId;
	} else if (showsAlsoSets) {
		describedBy = alsoSetsId;
	}

	return (
		<div className="flex min-w-0 flex-col gap-0.5">
			<div className="flex items-center gap-2">
				<Switch
					size="sm"
					checked={checked && !locked}
					disabled={locked}
					pending={pending}
					aria-label={label}
					aria-describedby={describedBy}
					data-agent-confirm={showsAlsoSets ? `${confirm} ${alsoSets}` : confirm}
					onCheckedChange={(next, details) => {
						details.cancel();
						onChange(next);
					}}
				/>
				<span className="text-xs text-muted-foreground" aria-hidden>
					Post on the work
				</span>
			</div>
			{showsAlsoSets && (
				<p id={alsoSetsId} className="text-xs text-muted-foreground">
					{alsoSets}
				</p>
			)}
			{locked && (
				<p id={noteId} className="text-xs text-muted-foreground">
					{lockedBecause}
				</p>
			)}
		</div>
	);
}

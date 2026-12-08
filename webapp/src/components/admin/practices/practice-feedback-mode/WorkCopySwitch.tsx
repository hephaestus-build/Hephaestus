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
	pending = false,
	onChange,
}: WorkCopySwitchProps) {
	const noteId = useId();
	const locked = lockedBecause !== null;

	return (
		<div className="flex min-w-0 flex-col gap-0.5">
			<div className="flex items-center gap-2">
				<Switch
					size="sm"
					checked={checked && !locked}
					disabled={locked}
					pending={pending}
					aria-label={label}
					aria-describedby={locked ? noteId : undefined}
					data-agent-confirm={confirm}
					onCheckedChange={(next, details) => {
						details.cancel();
						onChange(next);
					}}
				/>
				<span className="text-xs text-muted-foreground" aria-hidden>
					Post on the work
				</span>
			</div>
			{locked && (
				<p id={noteId} className="text-xs text-muted-foreground">
					{lockedBecause}
				</p>
			)}
		</div>
	);
}

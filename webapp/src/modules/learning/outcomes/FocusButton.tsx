import { PlusIcon, TargetIcon } from "lucide-react";

import { Button } from "@/components/ui/button";

export interface FocusButtonProps {
	/** The reader has the outcome in focus. */
	inFocus: boolean;
	pending: boolean;
	onToggle: () => void;
}

/** Puts an outcome in the reader's focus, or takes it out. Only the reader sees what is in focus. */
export function FocusButton({ inFocus, pending, onToggle }: FocusButtonProps) {
	return (
		<Button
			variant="outline"
			pending={pending}
			data-agent-confirm={
				inFocus
					? "Takes this outcome out of what you have in focus."
					: "Adds this outcome to what you have in focus."
			}
			onClick={onToggle}
		>
			{inFocus ? (
				<TargetIcon aria-hidden data-icon="inline-start" />
			) : (
				<PlusIcon aria-hidden data-icon="inline-start" />
			)}
			{inFocus ? "Remove from focus" : "Add to focus"}
		</Button>
	);
}

import { PaperclipIcon } from "lucide-react";

import { Toggle } from "@/components/ui/toggle";

export interface AttachPageToggleProps {
	/** The question carries the page. */
	attached: boolean;
	onAttachedChange: (attached: boolean) => void;
}

/**
 * **Attach this page** in the composer (ADR 0170 decision 6): pressed, the next question carries the
 * page, and Hephaestus reads it to answer. Off, Hephaestus never reads the page. It carries
 * `data-agent-hidden`, because the page tools never decide what goes to the person's model.
 */
export function AttachPageToggle({ attached, onAttachedChange }: AttachPageToggleProps) {
	return (
		<Toggle
			data-agent-hidden
			variant="outline"
			size="sm"
			pressed={attached}
			onPressedChange={(pressed) => onAttachedChange(pressed)}
		>
			<PaperclipIcon aria-hidden />
			Attach this page
		</Toggle>
	);
}

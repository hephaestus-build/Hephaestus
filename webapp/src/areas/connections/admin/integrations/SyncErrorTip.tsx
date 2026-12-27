import { AlertCircleIcon } from "lucide-react";

import { TipPopover } from "@/components/patterns/content/TipPopover";
import { Button } from "@/components/ui/button";
import { PopoverTitle } from "@/components/ui/popover";

/** Reveal the error from a sync run or resource on hover or press. */
export function SyncErrorTip({
	label,
	message,
}: {
	/** Identify the affected run or resource even when several rows have errors. */
	label: string;
	message: string;
}) {
	return (
		<TipPopover
			trigger={<Button variant="ghost" size="icon-sm" aria-label={label} />}
			align="end"
			content={
				<>
					<PopoverTitle>Sync error</PopoverTitle>
					<p className="wrap-anywhere">{message}</p>
				</>
			}
		>
			<AlertCircleIcon className="size-4 text-destructive" aria-hidden />
		</TipPopover>
	);
}

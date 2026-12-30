import { CopyIcon } from "lucide-react";
import { LoadingRegion } from "@/components/ui/loading-region";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { CodeBlock, CodeBlockContent } from "@/components/ui/code-block";
import {
	Dialog,
	DialogBody,
	DialogClose,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
	DialogTrigger,
} from "@/components/ui/dialog";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

import { type CopiedList, itemCount } from "./work-log-markdown";

/** `tooLong`: the range holds more than the server lists at once, so nothing is copied. */
export type WorkCopyState = PanelState<{ copy: CopiedList }> | { status: "tooLong" };

export interface CopyWorkActionProps {
	codeOnly?: boolean;
	open: boolean;
	onOpenChange: (open: boolean) => void;
	state: WorkCopyState;
	onCopy: (copy: CopiedList) => void;
}

/**
 * A work log's section action: the whole range as text for a standup note or a report. The dialog
 * shows exactly what will be pasted, with its range and what is missing, before anything is copied.
 */
export function CopyWorkAction({
	codeOnly = false,
	open,
	onOpenChange,
	state,
	onCopy,
}: CopyWorkActionProps) {
	const title = codeOnly ? "Copy code activity" : "Copy as text";
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			<DialogTrigger render={<Button variant="outline" size="sm" />}>
				<CopyIcon data-icon="inline-start" />
				{title}
			</DialogTrigger>
			<DialogContent className="sm:max-w-2xl">
				<DialogHeader>
					<DialogTitle>{title}</DialogTitle>
					<DialogDescription>
						{codeOnly
							? "You’ll copy only activity from source control for the selected dates."
							: "Preview the activity you’ll copy for the selected dates."}
					</DialogDescription>
				</DialogHeader>
				<DialogBody>
					<WorkCopyBody state={state} />
				</DialogBody>
				<DialogFooter>
					<DialogClose render={<Button variant="outline" />}>Close</DialogClose>
					{state.status === "ready" && state.copy.count > 0 && (
						<Button onClick={() => onCopy(state.copy)}>Copy {itemCount(state.copy.count)}</Button>
					)}
				</DialogFooter>
			</DialogContent>
		</Dialog>
	);
}

function WorkCopyBody({ state }: Pick<CopyWorkActionProps, "state">) {
	switch (state.status) {
		case "loading": {
			return (
				<LoadingRegion label="Loading the text…">
					<Skeleton className="h-64 w-full" />
				</LoadingRegion>
			);
		}
		case "error": {
			return (
				<QueryErrorAlert
					error={state.error}
					title="We could not load the text"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			);
		}
		case "tooLong": {
			return (
				<p className="text-sm">
					This range has more than 1,000 items. Choose a shorter range to copy them.
				</p>
			);
		}
		case "ready": {
			return state.copy.count === 0 ? (
				<p className="text-sm">No activity in this range.</p>
			) : (
				<CodeBlock size="sm">
					<CodeBlockContent wrap aria-label="Text to copy">
						{state.copy.text}
					</CodeBlockContent>
				</CodeBlock>
			);
		}
	}
}

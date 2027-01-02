import type { ComponentProps } from "react";

import {
	Dialog,
	DialogBody,
	DialogContent,
	DialogDescription,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { setupForName } from "@/domain/integrations/setup";
import { FileSelection } from "./FileSelection";

const setup = setupForName("Figma");

export interface IncludeFilesDialogProps extends ComponentProps<typeof FileSelection> {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** Where focus goes on close, when the dialog opened without its button. */
	finalFocus?: () => HTMLElement | null;
}

/** The step that includes one Figma file or folder. It stays open while the server stores the choice. */
export function IncludeFilesDialog({
	open,
	onOpenChange,
	finalFocus,
	...selection
}: IncludeFilesDialogProps) {
	const pending = selection.check.status === "checked" && selection.check.pending === true;
	return (
		<Dialog
			open={open}
			onOpenChange={(next, details) => {
				if (!next && pending) {
					details.cancel();
					return;
				}
				onOpenChange(next);
			}}
		>
			<DialogContent className="sm:max-w-lg" showCloseButton={!pending} finalFocus={finalFocus}>
				<DialogHeader>
					<DialogTitle>Include files</DialogTitle>
					<DialogDescription>{setup.select?.(setup.scope, setup.source.name)}</DialogDescription>
				</DialogHeader>
				<DialogBody>
					<FileSelection {...selection} />
				</DialogBody>
			</DialogContent>
		</Dialog>
	);
}

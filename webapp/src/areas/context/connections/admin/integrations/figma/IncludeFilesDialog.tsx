import type { ComponentProps } from "react";

import {
	Dialog,
	DialogBody,
	DialogContent,
	DialogDescription,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { FileSelection } from "@/integrations/figma/components/FileSelection";
import { setup } from "@/integrations/figma/setup";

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
	const saving = selection.check.status === "checked" && selection.check.saving === true;
	return (
		<Dialog
			open={open}
			onOpenChange={(next, details) => {
				if (!next && saving) {
					details.cancel();
					return;
				}
				onOpenChange(next);
			}}
		>
			<DialogContent className="sm:max-w-lg" showCloseButton={!saving} finalFocus={finalFocus}>
				<DialogHeader>
					<DialogTitle>Include files</DialogTitle>
					<DialogDescription>{setup.select()}</DialogDescription>
				</DialogHeader>
				<DialogBody>
					<FileSelection {...selection} />
				</DialogBody>
			</DialogContent>
		</Dialog>
	);
}

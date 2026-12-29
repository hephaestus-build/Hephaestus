import type { PracticeFileCheckRequest } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogBody,
	DialogHeader,
	DialogTitle,
	DialogDescription,
	DialogContent,
	DialogTrigger,
} from "@/components/ui/dialog";
import { WorkspacePracticeFolder } from "./WorkspacePracticeFolder";

export function WorkspacePracticeImportDialog({
	open,
	onOpenChange,
	onImport,
	onReset,
	pending,
	refusal,
}: {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	onImport: (folder: PracticeFileCheckRequest, practiceSlug: string) => void;
	onReset: () => void;
	pending: boolean;
	refusal?: string;
}) {
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			<DialogTrigger render={<Button variant="outline" />}>Import practice folder</DialogTrigger>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>Import practice folder</DialogTitle>
					<DialogDescription>
						The folder name becomes the practice identifier. You can review the draft before you
						publish it and put it in use.
					</DialogDescription>
				</DialogHeader>
				<DialogBody>
					<WorkspacePracticeFolder
						onImport={onImport}
						disabled={pending}
						create={{ onReset, refusal }}
					/>
				</DialogBody>
			</DialogContent>
		</Dialog>
	);
}

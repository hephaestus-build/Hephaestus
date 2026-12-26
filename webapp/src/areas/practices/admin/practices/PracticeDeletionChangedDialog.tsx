import {
	AlertDialog,
	AlertDialogContent,
	AlertDialogHeader,
	AlertDialogTitle,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogCancel,
} from "@/components/ui/alert-dialog";

interface PracticeDeletionChangedDialogProps {
	subject: "practice" | "group" | "draft";
	onClose: () => void;
}

export function PracticeDeletionChangedDialog({
	subject,
	onClose,
}: PracticeDeletionChangedDialogProps) {
	return (
		<AlertDialog
			open
			onOpenChange={(open) => {
				if (!open) {
					onClose();
				}
			}}
		>
			<AlertDialogContent>
				<AlertDialogHeader>
					<AlertDialogTitle>This {subject} changed</AlertDialogTitle>
					<AlertDialogDescription>
						Nothing was deleted. Review the {subject} in the list before you try again.
					</AlertDialogDescription>
				</AlertDialogHeader>
				<AlertDialogFooter>
					<AlertDialogCancel>Close</AlertDialogCancel>
				</AlertDialogFooter>
			</AlertDialogContent>
		</AlertDialog>
	);
}

import { EyeOffIcon } from "lucide-react";
import { type ReactElement, useRef, useState } from "react";

import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";

export interface HidePersonActionProps {
	name: string;
	pending: boolean;
	onConfirm: () => void;
	renderTrigger?: (open: () => void) => ReactElement;
}

/**
 * An admin's way to leave a person out of every activity page, public and private, for someone who
 * asks and has no account to hide themselves with. It asks first, since the person then leaves the
 * very list this button sits in.
 */
export function HidePersonAction({
	name,
	pending,
	onConfirm,
	renderTrigger,
}: HidePersonActionProps) {
	const [open, setOpen] = useState(false);
	const titleRef = useRef<HTMLHeadingElement>(null);
	return (
		<>
			{renderTrigger?.(() => setOpen(true)) ?? (
				<Button
					pending={pending}
					variant="outline"
					size="sm"
					focusableWhenDisabled
					onClick={() => setOpen(true)}
				>
					<EyeOffIcon aria-hidden />
					{pending ? "Hiding…" : "Hide from activity"}
				</Button>
			)}
			<AlertDialog open={open} onOpenChange={setOpen}>
				<AlertDialogContent initialFocus={() => titleRef.current}>
					<AlertDialogHeader>
						<AlertDialogTitle ref={titleRef} tabIndex={-1}>
							Hide {name} from activity?
						</AlertDialogTitle>
						<AlertDialogDescription>
							This hides {name} from public and workspace activity and excludes their contributions
							from both totals. Their work stays in the source repositories. Select Undo right away
							or find them under Hidden in People.
						</AlertDialogDescription>
					</AlertDialogHeader>
					<AlertDialogFooter>
						<AlertDialogCancel>Cancel</AlertDialogCancel>
						<AlertDialogAction
							onClick={() => {
								setOpen(false);
								onConfirm();
							}}
						>
							Hide
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
		</>
	);
}

import { Pencil, Trash2 } from "lucide-react";
import type { ReactNode, Ref } from "react";

import { Button } from "@/components/ui/button";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";

interface EditDeleteActionsProps {
	/** The row name, read with each action and shown in its tooltip. */
	name: string;
	/** Prevent competing edits while a request for this row is in flight. */
	disabled?: boolean;
	/** ID of the visible explanation when this row cannot be deleted. */
	deleteBlockedBy?: string;
	/** Restore focus if the row leaves while Delete has focus. */
	deleteRef?: Ref<HTMLButtonElement>;
	onEdit: () => void;
	/** Open the confirmation for this row. */
	onDelete: () => void;
	/** A primary row action, such as managing access. */
	children?: ReactNode;
}

/** End a table row with named actions. Keep the confirmation and the request in the parent. */
export function EditDeleteActions({
	name,
	disabled = false,
	deleteBlockedBy,
	deleteRef,
	onEdit,
	onDelete,
	children,
}: EditDeleteActionsProps) {
	const edit = `Edit ${name}`;
	const remove = `Delete ${name}`;
	return (
		<div className="flex items-center justify-end gap-1 pointer-coarse:gap-3">
			{children}
			<Tooltip type="label">
				<TooltipTrigger
					render={
						<Button
							variant="quiet"
							size="icon-sm"
							aria-label={edit}
							focusableWhenDisabled
							disabled={disabled}
							onClick={onEdit}
						/>
					}
				>
					<Pencil aria-hidden />
				</TooltipTrigger>
				<TooltipContent>{edit}</TooltipContent>
			</Tooltip>
			<Tooltip type="label">
				<TooltipTrigger
					render={
						<Button
							ref={deleteRef}
							variant="ghost"
							size="icon-sm"
							aria-label={remove}
							aria-describedby={deleteBlockedBy}
							disabled={disabled || deleteBlockedBy !== undefined}
							focusableWhenDisabled
							onClick={onDelete}
						/>
					}
				>
					<Trash2 className="text-destructive" aria-hidden />
				</TooltipTrigger>
				<TooltipContent>{remove}</TooltipContent>
			</Tooltip>
		</div>
	);
}

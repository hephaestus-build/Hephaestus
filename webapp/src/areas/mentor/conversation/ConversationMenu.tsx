import { EllipsisIcon, Trash2Icon } from "lucide-react";
import { useState } from "react";

import { ConfirmDialog } from "@/components/common/ConfirmDialog";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";

export interface ConversationMenuProps {
	/** `pending` while the server deletes the conversation. `error` when it did not. */
	status: "idle" | "pending" | "error";
	/** The developer confirmed. */
	onDelete: () => void;
}

/**
 * What the developer does to their whole conversation. Deleting it asks first: it erases every
 * message, the answers that used them and what Hephaestus kept of them, and cannot be undone.
 */
export function ConversationMenu({ status, onDelete }: ConversationMenuProps) {
	const [confirming, setConfirming] = useState<true | null>(null);
	const pending = status === "pending";
	return (
		<div className="flex flex-col items-end gap-2">
			<DropdownMenu>
				<DropdownMenuTrigger
					render={
						<Button
							variant="ghost"
							size="icon"
							aria-label="Conversation options"
							aria-busy={pending}
						/>
					}
				>
					<EllipsisIcon />
				</DropdownMenuTrigger>
				<DropdownMenuContent align="end" className="w-auto min-w-52">
					<DropdownMenuItem
						variant="destructive"
						disabled={pending}
						onSelect={() => setConfirming(true)}
					>
						<Trash2Icon />
						Delete this conversation
					</DropdownMenuItem>
				</DropdownMenuContent>
			</DropdownMenu>
			{pending && (
				<p role="status" className="sr-only">
					Deleting the conversation…
				</p>
			)}
			{status === "error" && (
				<Alert variant="destructive">
					<AlertDescription>The conversation was not deleted. Try again.</AlertDescription>
				</Alert>
			)}
			<ConfirmDialog
				subject={confirming}
				title={() => "Delete this conversation?"}
				description="Hephaestus deletes every message in it and the answers that used them. Your messages stay in Slack. Hephaestus’s answers leave Slack if they are less than 24 hours old. You cannot undo this."
				confirmLabel="Delete conversation"
				onConfirm={onDelete}
				onClose={() => setConfirming(null)}
			/>
		</div>
	);
}

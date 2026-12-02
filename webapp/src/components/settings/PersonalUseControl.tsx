import { Button } from "@/components/ui/button";
import type { PersonalReadiness } from "@/lib/conversation-availability";

export interface PersonalUseControlProps {
	/** The person's AI readiness outside a workspace (`GET /user/personal-ai`). */
	readiness: PersonalReadiness | "READY";
	onConfirm: () => void;
	onWithdraw: () => void;
	isSaving?: boolean;
}

/**
 * Whether the person's AI choice also covers the questions they ask outside a workspace, and the one
 * control that turns it the other way. Readiness checks this before a model or a cap, so a choice
 * that is not set up yet or ready is one the person already confirmed. With no AI choice, or No AI,
 * there is nothing to confirm, so nothing shows.
 */
export function PersonalUseControl({
	readiness,
	onConfirm,
	onWithdraw,
	isSaving = false,
}: PersonalUseControlProps) {
	if (readiness === "CHOOSE_AI" || readiness === "AI_OFF") {
		return null;
	}
	const confirmed = readiness !== "CONFIRM_SCOPE";
	return (
		<div className="flex flex-col gap-2 rounded-lg border p-4 sm:flex-row sm:items-center sm:justify-between sm:gap-4">
			<p className="text-sm">
				{confirmed
					? "Your AI choice also covers the questions you ask outside a workspace."
					: "Your AI choice covers your work in workspaces. It can also cover the questions you ask outside a workspace."}
			</p>
			<Button
				variant={confirmed ? "outline" : "default"}
				pending={isSaving}
				onClick={confirmed ? onWithdraw : onConfirm}
			>
				{confirmed ? "Stop using it outside a workspace" : "Use it outside a workspace too"}
			</Button>
		</div>
	);
}

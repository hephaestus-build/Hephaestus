import type { PersonalAiState } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import { Item, ItemActions, ItemContent, ItemDescription } from "@/components/ui/item";

export interface PersonalUseControlProps {
	/** The person's AI readiness outside a workspace (`GET /user/personal-ai`). */
	readiness: PersonalAiState;
	onConfirm: () => void;
	onWithdraw: () => void;
	pending?: boolean;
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
	pending = false,
}: PersonalUseControlProps) {
	if (readiness === "CHOOSE_AI" || readiness === "AI_OFF") {
		return null;
	}
	const confirmed = readiness !== "CONFIRM_SCOPE";
	return (
		<Item variant="outline">
			<ItemContent>
				<ItemDescription>
					{confirmed
						? "Your AI choice also covers the questions you ask outside a workspace."
						: "Your AI choice covers your work in workspaces. It can also cover the questions you ask outside a workspace."}
				</ItemDescription>
			</ItemContent>
			<ItemActions>
				<Button
					variant={confirmed ? "outline" : "default"}
					pending={pending}
					onClick={confirmed ? onWithdraw : onConfirm}
				>
					{confirmed ? "Stop using it outside a workspace" : "Use it outside a workspace too"}
				</Button>
			</ItemActions>
		</Item>
	);
}

import { useId } from "react";

import type { PersonalAiState } from "@/api/types.gen";
import { Button } from "@/components/ui/button";

/**
 * The version of the text below, which the confirmation sends. Raise it here and in
 * `PersonalAiScope.TEXT_VERSION` when the text names something new that the model reads: the server
 * then asks everyone again, because an old confirmation does not cover it.
 */
export const PERSONAL_USE_TEXT_VERSION = 2;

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
 *
 * The text names everything the model reads (`PERSONAL_USE_TEXT_VERSION`).
 */
export function PersonalUseControl({
	readiness,
	onConfirm,
	onWithdraw,
	pending = false,
}: PersonalUseControlProps) {
	const textId = useId();
	if (readiness === "CHOOSE_AI" || readiness === "AI_OFF") {
		return null;
	}
	const confirmed = readiness !== "CONFIRM_SCOPE";
	return (
		<div className="flex flex-col gap-2 rounded-lg border p-4 sm:flex-row sm:items-center sm:justify-between sm:gap-4">
			<p id={textId} className="text-sm">
				{confirmed
					? "Your AI choice also covers the questions you ask outside a workspace. To answer, the AI model reads your question, your earlier messages there and your goal."
					: "Your AI choice covers your work in workspaces. It can also cover the questions you ask outside a workspace. To answer, the AI model then reads your question, your earlier messages there and your goal."}
			</p>
			<Button
				variant={confirmed ? "outline" : "default"}
				pending={pending}
				aria-describedby={textId}
				onClick={confirmed ? onWithdraw : onConfirm}
			>
				{confirmed ? "Stop using it outside a workspace" : "Use it outside a workspace too"}
			</Button>
		</div>
	);
}

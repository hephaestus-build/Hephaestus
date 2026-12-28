import { useState } from "react";

import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";

export interface TakeBackTeamQuestionProps {
	/** This question's take-back is in flight. */
	pending?: boolean;
	/**
	 * No answer arrived for the last take-back. It makes no claim about the question: a lost answer can follow a
	 * take-back that the server made, and the discussion is read again.
	 */
	failed?: boolean;
	/** The member confirmed. The question's words and name leave the discussion for good. */
	onTakeBack: () => void;
	/** The heading that takes focus when the removed question takes this button off the page. */
	headingId: string;
}

/** Confirms removal of the question, its author’s name and the answer. The thread keeps a placeholder. */
export function TakeBackTeamQuestion({
	pending = false,
	failed = false,
	onTakeBack,
	headingId,
}: TakeBackTeamQuestionProps) {
	const [confirming, setConfirming] = useState(false);
	const keepFocusOnHeading = useFocusOnLeave(headingId);
	return (
		<div className="flex flex-col items-start gap-1">
			<Button
				ref={keepFocusOnHeading}
				variant="ghost"
				size="sm"
				pending={pending}
				data-agent-confirm="Takes back your question for good after you confirm."
				onClick={() => setConfirming(true)}
			>
				{pending ? "Taking back…" : "Take back"}
			</Button>
			{failed && !pending && (
				<p role="alert" className="text-sm text-destructive">
					We could not confirm that your question was taken back. Try again.
				</p>
			)}
			<ConfirmDialog
				subject={confirming ? true : null}
				title={() => "Take back your question?"}
				description="This removes your name, your question and Hephaestus’s answer from the discussion. A placeholder marks the removed message. You cannot undo this."
				confirmLabel="Take back question"
				onConfirm={onTakeBack}
				onClose={() => setConfirming(false)}
			/>
		</div>
	);
}

import type { ReactNode } from "react";
import type { ProviderReference } from "@/domain/items/item-reference";
import type { StepUpChallenge } from "@/lib/problem-detail";
import { CommentsOnWork } from "./CommentsOnWork";
import { useWorkComments } from "./use-work-comments";
import type { CheckedProblems } from "./work-comments";

/** The comments on one piece of work, with the answers and removals that the reader may ask for. */
export function CommentsOnWorkContainer({
	workspaceSlug,
	itemId,
	work,
	checks,
	confirmAccess,
}: {
	workspaceSlug: string;
	itemId: string;
	work: ProviderReference;
	/** The checks whose problems the comments tell. */
	checks: readonly CheckedProblems[];
	/** The dialog that asks for a recent sign-in, when the server refused a change without one. */
	confirmAccess: (refused: {
		challenge: StepUpChallenge | undefined;
		onClose: () => void;
	}) => ReactNode;
}) {
	const { challenge, dismissChallenge, ...comments } = useWorkComments(
		workspaceSlug,
		itemId,
		checks,
	);
	return (
		<>
			<CommentsOnWork work={work} {...comments} />
			{confirmAccess({ challenge, onClose: dismissChallenge })}
		</>
	);
}

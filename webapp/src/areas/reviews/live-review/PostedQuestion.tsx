import { MessageCircleQuestionIcon } from "lucide-react";
import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { address } from "@/lib/external-address";
import { isVisibleReference, type ProviderReference } from "@/lib/item-reference";
import type { UnconfirmedComment } from "./live-review";

/** The answer of a person to whether a comment is on the work. Absent where the reader may not answer. */
export interface SettleAction {
	/** The comment whose answer is on its way. */
	pending?: string;
	/** Why the last answer did not arrive. */
	failed?: string;
	run: (comment: string, posted: boolean) => void;
}

export interface PostedQuestionProps {
	work: ProviderReference;
	comment: UnconfirmedComment;
	settle?: SettleAction;
}

/**
 * A comment that Hephaestus sent to the work, and that the tool did not confirm. A person looks at
 * the work and says whether it is there.
 */
export function PostedQuestion({ work, comment, settle }: PostedQuestionProps) {
	const visible = isVisibleReference(work) ? work : undefined;
	const href = address(visible?.url)?.href;
	const pending = settle?.pending === comment.id;
	return (
		<Alert>
			<MessageCircleQuestionIcon aria-hidden />
			<AlertTitle>{settle ? "Was this comment posted?" : "Comment not confirmed yet"}</AlertTitle>
			<AlertDescription className="grid gap-1.5">
				<p>
					Hephaestus sent a comment with this feedback
					{visible
						? `, and ${visible.origin.name} did not confirm it.`
						: ", and nothing confirmed it."}
				</p>
				{comment.problems.length > 0 && (
					<ul className="list-disc ps-5">
						{comment.problems.map((problem) => (
							<li key={problem}>{problem}</li>
						))}
					</ul>
				)}
				{visible && href !== undefined && (
					<p>
						<InlineLink tone="prose" href={href} external>
							Open in {visible.origin.name}
						</InlineLink>
					</p>
				)}
				{settle?.failed !== undefined && (
					<p role="alert" className="text-destructive">
						{settle.failed}
					</p>
				)}
			</AlertDescription>
			{settle && (
				<AlertAction>
					<div className="flex flex-wrap gap-2">
						<Button
							variant="outline"
							size="sm"
							pending={pending}
							onClick={() => settle.run(comment.id, true)}
						>
							It was posted
						</Button>
						<Button
							variant="outline"
							size="sm"
							pending={pending}
							onClick={() => settle.run(comment.id, false)}
						>
							It was not posted
						</Button>
					</div>
				</AlertAction>
			)}
		</Alert>
	);
}

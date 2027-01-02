import { cn } from "cn";
import { MessageCircleQuestionIcon } from "lucide-react";
import { type ReactNode, type RefObject, useId, useRef } from "react";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, statusToneClass } from "@/components/patterns/status/status-def";
import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { AlertDialog, AlertDialogTrigger } from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import type { ProviderReference } from "@/domain/items/item-reference";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import { address } from "@/lib/external-address";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { CommentRemoval, WorkComment } from "./live-review";
import { COMMENT_STATE_DEFS } from "./live-review-defs";

interface CommentAction {
	/** The comment whose request is on its way. */
	pending?: string;
	/** The last request that was not saved. */
	failed?: { comment: string; message: string };
}

/** The answer of a person to whether a comment is on the work. */
export interface SettleAction extends CommentAction {
	run: (comment: string, posted: boolean) => void;
}

/** The author of the work has a comment removed. It names the comment by its `removalKey`. */
export interface RemoveAction extends CommentAction {
	run: (removalKey: string) => void;
}

export interface CommentsFailure {
	error: unknown;
	pending: boolean;
	onRetry: () => void;
}

export interface CommentsOnWorkProps {
	work: ProviderReference;
	comments?: readonly WorkComment[];
	/** The last read failed. The comments are the last known ones. */
	failure?: CommentsFailure;
	/** Absent where the reader may not answer. */
	settle?: SettleAction;
	remove?: RemoveAction;
}

/**
 * What Hephaestus planned to say or said on the work itself. It never repeats a comment that nobody
 * could confirm, so a person looks at the work and says whether the comment is there.
 */
export function CommentsOnWork({ work, comments, failure, settle, remove }: CommentsOnWorkProps) {
	const heading = useRef<HTMLHeadingElement>(null);
	// A successful retry removes its button, and the whole section when there is no comment.
	const retryRef = useFocusOnLeave("main-content");
	const unconfirmed = comments?.filter(({ state }) => state === "unconfirmed") ?? [];
	const listed = comments?.filter(({ state }) => state !== "unconfirmed") ?? [];
	const known = unconfirmed.length + listed.length > 0;
	// One request at a time: the reply to an earlier one must not bring an old state back.
	const busy = settle?.pending !== undefined || remove?.pending !== undefined;
	if (!known && failure === undefined) {
		return null;
	}
	return (
		<Section title="Comments on the work" level={2} headingRef={heading}>
			{failure && (
				<QueryErrorAlert
					title={
						known
							? "We could not refresh the comments. They show the last known state."
							: "Couldn’t load the comments on the work"
					}
					retryRef={retryRef}
					{...failure}
				/>
			)}
			{unconfirmed.map((comment) => (
				<PostedQuestion
					key={comment.id}
					work={work}
					comment={comment}
					settle={settle}
					busy={busy}
					removal={
						<Removal work={work} comment={comment} remove={remove} busy={busy} heading={heading} />
					}
					heading={heading}
				/>
			))}
			{listed.length > 0 && (
				<ul className="grid min-w-0 divide-y rounded-lg border">
					{listed.map((comment) => (
						<CommentRow
							key={comment.id}
							comment={comment}
							removal={
								<Removal
									work={work}
									comment={comment}
									remove={remove}
									busy={busy}
									heading={heading}
								/>
							}
						/>
					))}
				</ul>
			)}
		</Section>
	);
}

function CommentRow({ comment, removal }: { comment: WorkComment; removal: ReactNode }) {
	const { label, icon: Icon, badgeVariant } = definitionFor(COMMENT_STATE_DEFS, comment.state);
	return (
		<li className="grid min-w-0 gap-0.5 px-3 py-2">
			<div className="flex min-w-0 items-start gap-2">
				<Icon aria-hidden className={cn("mt-0.5 size-4 shrink-0", statusToneClass(badgeVariant))} />
				<div className="grid min-w-0 gap-0.5">
					<Problems problems={comment.problems} />
					<p className="text-xs text-muted-foreground">
						{label}
						{comment.answered && (
							<>
								{" · "}
								{comment.answered.by === undefined
									? "Somebody checked the work"
									: `${comment.answered.by} checked the work`}
								{comment.answered.at && (
									<>
										{" "}
										<RelativeTime value={comment.answered.at} />
									</>
								)}
							</>
						)}
					</p>
					{removal}
				</div>
			</div>
		</li>
	);
}

function Problems({ problems }: Pick<WorkComment, "problems">) {
	if (problems.length === 0) {
		return <p>Feedback on this work</p>;
	}
	return problems.map((problem) => <p key={problem}>{problem}</p>);
}

function PostedQuestion({
	work,
	comment,
	settle,
	busy,
	removal,
	heading,
}: Pick<CommentsOnWorkProps, "work" | "settle"> & {
	comment: WorkComment;
	busy: boolean;
	removal: ReactNode;
	heading: RefObject<HTMLHeadingElement | null>;
}) {
	const id = useId();
	// The answered question leaves the page with the button that had focus.
	const keepFocus = useFocusOnLeave(heading);
	const visible = isVisibleReference(work) ? work : undefined;
	const href = address(visible?.url)?.href;
	const pending = settle?.pending === comment.id;
	const blocked = busy && !pending;
	return (
		<Alert ref={keepFocus} role="group" aria-labelledby={`${id}-question ${id}-problems`}>
			<MessageCircleQuestionIcon aria-hidden />
			<AlertTitle id={`${id}-question`}>
				{settle ? "Is this comment on the work?" : "Comment not confirmed yet"}
			</AlertTitle>
			<AlertDescription className="grid gap-1.5">
				<div id={`${id}-problems`}>
					<Problems problems={comment.problems} />
				</div>
				<p>
					{visible
						? `Hephaestus sent this comment, and ${visible.origin.name} did not confirm it.`
						: "Hephaestus sent this comment, and nothing confirmed it."}
					{settle && " If you answer No, Hephaestus may send it again."}
				</p>
				{visible && href !== undefined && (
					<p>
						<InlineLink tone="prose" href={href} external>
							Open in {visible.origin.name}
						</InlineLink>
					</p>
				)}
				{settle?.failed?.comment === comment.id && (
					<p role="alert" className="text-destructive">
						{settle.failed.message}
					</p>
				)}
				{removal}
			</AlertDescription>
			{settle && (
				<AlertAction>
					<div className="flex flex-wrap gap-2">
						<Button
							variant="outline"
							size="sm"
							pending={pending}
							disabled={blocked}
							focusableWhenDisabled
							data-agent-confirm="Says that the comment is on the work."
							onClick={() => settle.run(comment.id, true)}
						>
							Yes
						</Button>
						<Button
							variant="outline"
							size="sm"
							pending={pending}
							disabled={blocked}
							focusableWhenDisabled
							data-agent-confirm="Says that the comment is not on the work, so Hephaestus may send it again."
							onClick={() => settle.run(comment.id, false)}
						>
							No
						</Button>
					</div>
				</AlertAction>
			)}
		</Alert>
	);
}

const REMOVAL_NOTES: Partial<Record<CommentRemoval, string>> = {
	asked: "Hephaestus is removing this comment.",
	held: "The removal waits, because silent mode or the emergency stop is on. It continues by itself afterwards.",
	failed: "Hephaestus could not remove this comment.",
};

/** What became of a request to remove the comment, and the button where the reader may ask for it. */
function Removal({
	work,
	comment: { removal, removalKey, problems },
	remove,
	busy,
	heading,
}: Pick<CommentsOnWorkProps, "work" | "remove"> & {
	comment: WorkComment;
	busy: boolean;
	heading: RefObject<HTMLHeadingElement | null>;
}) {
	const button = useRef<HTMLButtonElement>(null);
	// The button leaves the page once the server has the request.
	const keepFocus = useFocusOnLeave(heading);
	if (removal === undefined) {
		return null;
	}
	const note = REMOVAL_NOTES[removal];
	const offered = removal === "available" || removal === "failed";
	const pending = remove?.pending !== undefined && remove.pending === removalKey;
	return (
		<>
			{note !== undefined && <p className="text-muted-foreground">{note}</p>}
			{remove?.failed !== undefined && remove.failed.comment === removalKey && (
				<p role="alert" className="text-destructive">
					{remove.failed.message}
				</p>
			)}
			{remove && offered && removalKey !== undefined && (
				<div ref={keepFocus} className="pt-1">
					<AlertDialog>
						<AlertDialogTrigger
							render={
								<Button
									ref={button}
									variant="outline"
									size="sm"
									pending={pending}
									disabled={busy && !pending}
									focusableWhenDisabled
									aria-label={["Remove comment", ...problems].join(" · ")}
								>
									Remove comment
								</Button>
							}
						/>
						<ConfirmDialogContent
							title="Remove this comment?"
							description={`Hephaestus removes the whole comment from ${isVisibleReference(work) ? work.origin.name : "the work"}. You cannot bring it back.`}
							confirmLabel="Remove comment"
							confirmVariant="destructive"
							finalFocus={() =>
								button.current?.isConnected === true ? button.current : heading.current
							}
							onConfirm={() => remove.run(removalKey)}
						/>
					</AlertDialog>
				</div>
			)}
		</>
	);
}

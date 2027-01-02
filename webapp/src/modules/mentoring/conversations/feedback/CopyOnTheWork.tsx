import { cn } from "cn";
import type { CardProblem } from "@/api/types.gen";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import { sectionTitleVariants } from "@/components/patterns/page/section-title";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { ItemReference } from "@/domain/items/ItemReference";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { formatDayTime } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { useNow } from "@/lib/hooks/use-now";
import type { PanelState } from "@/lib/panel-state";

import {
	COPY_CHECKABLE_TEXT,
	COPY_STATE_TEXT,
	COPY_TITLE,
	copyEditText,
	type CopyOnTheWork as CopyOnTheWorkData,
	type CopyWords,
	noteLocation,
	stagedDeadlineText,
	UNKNOWN_COPY_STATE_TEXT,
	withheldReasonText,
	withdrawnText,
} from "@/domain/learning/copy-on-the-work";

export interface CopyOnTheWorkProps {
	/** The card read of one piece of the person's own feedback. */
	state: PanelState<{ copy: CopyOnTheWorkData }>;
	/**
	 * The card shows only its copy, because the page no longer shows the feedback. The section shows
	 * none of the copy's words or problems, which the card read does not carry, and says nothing of
	 * the page keeping the feedback.
	 */
	copyOnly?: boolean;
}

/**
 * The copy on the work of one piece of feedback, on its owner's practice page: what state it is in,
 * its exact words, the problems it states and the link to it. Every value comes from the card read;
 * nothing here derives a state.
 */
export function CopyOnTheWork({ state, copyOnly = false }: CopyOnTheWorkProps) {
	return (
		// Named, and with no heading of its own: the control that opened it says the same words.
		<section aria-label={COPY_TITLE} className="flex flex-col gap-3">
			{state.status === "loading" && (
				<LoadingRegion label="Loading the copy on the work…">
					<div className="flex flex-col gap-2">
						<Skeleton className="h-4 w-2/3" />
						<Skeleton className="h-4 w-1/3" />
					</div>
				</LoadingRegion>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load the copy on the work"
					onRetry={state.onRetry}
					pending={state.pending}
				/>
			)}
			{state.status === "ready" && (
				<>
					{!copyOnly && state.copy.copyState !== "NONE" && state.copy.copyState !== "UNKNOWN" && (
						<ItemReference
							to={state.copy.item.reference}
							level={
								state.copy.copyState === "STAGED" && isAvailableReference(state.copy.item.reference)
									? "preview"
									: "placed"
							}
						/>
					)}
					<CopyBody copy={state.copy} copyOnly={copyOnly} />
				</>
			)}
		</section>
	);
}

/** The card read found none for this feedback, such as feedback about a document. */
export function NoCopyOnTheWork() {
	return <p className="text-sm">{COPY_STATE_TEXT.NONE}</p>;
}

function CopyBody({ copy, copyOnly }: { copy: CopyOnTheWorkData; copyOnly: boolean }) {
	const now = new Date(useNow());
	const at = (date: Date) => formatDayTime(date, now);
	switch (copy.copyState) {
		case "NONE": {
			return <p className="text-sm">{COPY_STATE_TEXT.NONE}</p>;
		}
		case "STAGED": {
			return (
				<>
					<Lead
						text={COPY_STATE_TEXT.STAGED}
						detail={
							copy.deadlineAt === undefined ? undefined : stagedDeadlineText(at(copy.deadlineAt))
						}
					/>
					{!copyOnly && <Words words={copy.words} />}
					{!copyOnly && <Problems problems={copy.problems} />}
				</>
			);
		}
		case "POSTING": {
			return (
				<Lead text={COPY_STATE_TEXT.POSTING} detail={`Posting started ${at(copy.startedAt)}.`} />
			);
		}
		case "READBACK_FAILED": {
			return (
				<Lead
					text={
						copy.checkable
							? `${COPY_STATE_TEXT.READBACK_FAILED} ${COPY_CHECKABLE_TEXT}`
							: COPY_STATE_TEXT.READBACK_FAILED
					}
					detail={`Posting started ${at(copy.startedAt)}.`}
				/>
			);
		}
		case "POSTED": {
			const editText = copy.edit === undefined ? undefined : copyEditText(copy.edit);
			return (
				<>
					<Lead text={COPY_STATE_TEXT.POSTED} detail={`Posted ${at(copy.postedAt)}.`} />
					{editText !== undefined && <p className="text-sm">{editText}</p>}
					<ul className="flex flex-col gap-1 text-sm">
						{copy.copies.map((posted, index) => {
							const url = address(posted.externalUrl)?.href;
							return (
								<li key={posted.id} className="flex flex-wrap items-baseline gap-x-2 gap-y-1">
									{url !== undefined && (
										<InlineLink href={url} external>
											{copy.copies.length === 1
												? "View it on the work"
												: `View copy ${index + 1} on the work`}
										</InlineLink>
									)}
									{posted.kindLabel && <span>{posted.kindLabel.text}</span>}
									{(copy.copies.length > 1 || url === undefined) && (
										<span className="text-muted-foreground">Posted {at(posted.postedAt)}.</span>
									)}
								</li>
							);
						})}
					</ul>
					{!copyOnly && <Problems problems={copy.problems} />}
				</>
			);
		}
		case "WITHDRAWN": {
			const taken = `Taken off ${at(copy.withdrawnAt)}.`;
			return (
				<>
					<Lead
						text={withdrawnText(copy.withdrawnBy)}
						detail={copyOnly ? taken : `${taken} Your practice page keeps this feedback.`}
					/>
					{!copyOnly && <Words words={copy.words} />}
				</>
			);
		}
		case "DEADLINE_PASSED": {
			if (copyOnly) {
				return <Lead text={COPY_STATE_TEXT.DEADLINE_PASSED} />;
			}
			return (
				<>
					<Lead
						text={COPY_STATE_TEXT.DEADLINE_PASSED}
						detail="It was ready, and its words are kept."
					/>
					<Words words={copy.words} />
				</>
			);
		}
		case "WITHHELD": {
			return <Lead text={COPY_STATE_TEXT.WITHHELD} detail={withheldReasonText(copy.reason)} />;
		}
		case "UPDATED_LATER": {
			return <p className="text-sm">{COPY_STATE_TEXT.UPDATED_LATER}</p>;
		}
		case "REMOVAL_ASKED":
		case "REMOVED": {
			return <p className="text-sm">{COPY_STATE_TEXT[copy.copyState]}</p>;
		}
		case "UNKNOWN": {
			return <p className="text-sm">{UNKNOWN_COPY_STATE_TEXT}</p>;
		}
	}
}

function Lead({ text, detail }: { text: string; detail?: string }) {
	return (
		<p className="text-sm">
			{text}
			{detail !== undefined && <span className="text-muted-foreground"> {detail}</span>}
		</p>
	);
}

/** The exact words of the copy, written by Hephaestus, so rendered as untrusted text. */
function Words({ words }: { words: CopyWords }) {
	return (
		<div className="flex flex-col gap-2 rounded-md border p-3">
			{words.summary !== undefined && (
				<div className={UNTRUSTED_MARKDOWN_PROSE}>
					<UntrustedMarkdown>{words.summary}</UntrustedMarkdown>
				</div>
			)}
			{words.notes.length > 0 && (
				<ul className="flex flex-col gap-2">
					{words.notes.map((note, index) => (
						// Two notes can share a place and words; their order is their identity.
						<li key={`${index}:${noteLocation(note)}`} className="flex flex-col gap-1">
							<span className="font-mono text-xs break-all text-muted-foreground">
								{noteLocation(note)}
							</span>
							<div className={UNTRUSTED_MARKDOWN_PROSE}>
								<UntrustedMarkdown>{note.body}</UntrustedMarkdown>
							</div>
						</li>
					))}
				</ul>
			)}
		</div>
	);
}

function Problems({ problems }: { problems: CardProblem[] }) {
	if (problems.length === 0) {
		return null;
	}
	return (
		<div className="flex flex-col gap-1">
			<span className={cn(sectionTitleVariants({ size: "label" }))}>Problems in the copy</span>
			<ul className="flex flex-col gap-1 text-sm">
				{problems.map((problem) => (
					<li key={problem.problemId} className="break-words">
						{problem.label}
					</li>
				))}
			</ul>
		</div>
	);
}

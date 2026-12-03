import { useId } from "react";

import { InlineLink } from "@/components/common/InlineLink";
import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { SectionLabel } from "@/components/common/SectionLabel";
import { UNTRUSTED_MARKDOWN_PROSE, UntrustedMarkdown } from "@/components/common/UntrustedMarkdown";
import { useNow } from "@/components/common/use-now";
import { Badge } from "@/components/ui/badge";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDayTime } from "@/lib/dates";

import {
	COPY_STATE_TEXT,
	type CopyOnTheWork as CopyOnTheWorkData,
	type CopyProblem,
	type CopyWords,
	noteLocation,
	UNKNOWN_COPY_STATE_TEXT,
	withheldReasonText,
	withdrawnText,
} from "./copy-on-the-work";

export interface CopyOnTheWorkProps {
	/** The card read of one piece of the person's own feedback. */
	state: PanelState<{ copy: CopyOnTheWorkData }>;
}

/**
 * The copy on the work of one piece of feedback, on its owner's practice page: what state it is in,
 * its exact words and the problems it states. Every value comes from the card read; nothing here
 * derives a state.
 */
export function CopyOnTheWork({ state }: CopyOnTheWorkProps) {
	const labelId = useId();
	return (
		<section aria-labelledby={labelId} className="flex flex-col gap-3">
			<SectionLabel id={labelId}>Copy on the work</SectionLabel>
			{state.status === "loading" && (
				<div aria-busy="true" className="flex flex-col gap-2">
					<Skeleton className="h-4 w-2/3" />
					<Skeleton className="h-4 w-1/3" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load the copy on the work"
					onRetry={state.onRetry}
					pending={state.pending}
				/>
			)}
			{state.status === "ready" && <CopyBody copy={state.copy} />}
		</section>
	);
}

function CopyBody({ copy }: { copy: CopyOnTheWorkData }) {
	const now = new Date(useNow());
	const at = (date: Date) => formatDayTime(date, now);
	switch (copy.copyState) {
		case "NONE": {
			return <p className="text-sm">{COPY_STATE_TEXT.NONE}</p>;
		}
		case "PENDING": {
			return (
				<>
					<Lead text={COPY_STATE_TEXT.PENDING} detail={`It is due by ${at(copy.deadlineAt)}.`} />
					<Problems problems={copy.problems} />
				</>
			);
		}
		case "STAGED": {
			return (
				<>
					<Lead text={COPY_STATE_TEXT.STAGED} detail={`It posts by ${at(copy.deadlineAt)}.`} />
					<Words words={copy.words} />
					<Problems problems={copy.problems} />
				</>
			);
		}
		case "AWAITING_APPROVAL": {
			return (
				<>
					<Lead text={COPY_STATE_TEXT.AWAITING_APPROVAL} />
					<Words words={copy.words} />
					<Problems problems={copy.problems} />
				</>
			);
		}
		case "POSTING":
		case "READBACK_FAILED": {
			return (
				<Lead
					text={COPY_STATE_TEXT[copy.copyState]}
					detail={`Posting started ${at(copy.startedAt)}.`}
				/>
			);
		}
		case "POSTED": {
			return (
				<>
					<Lead text={COPY_STATE_TEXT.POSTED} detail={`Posted ${at(copy.postedAt)}.`} />
					<ul className="flex flex-col gap-1 text-sm">
						{copy.copies
							.filter((posted) => posted.externalUrl !== undefined)
							.map((posted, index, linked) => (
								<li key={posted.id}>
									<InlineLink href={posted.externalUrl} external>
										{linked.length === 1
											? "View it on the work"
											: `View copy ${index + 1} on the work`}
									</InlineLink>
								</li>
							))}
					</ul>
					<Problems problems={copy.problems} />
				</>
			);
		}
		case "WITHDRAWN": {
			return (
				<>
					<Lead
						text={withdrawnText(copy.withdrawnBy)}
						detail={`Taken off ${at(copy.withdrawnAt)}. Your practice page keeps this feedback.`}
					/>
					<Words words={copy.words} />
				</>
			);
		}
		case "DEADLINE_PASSED": {
			return copy.composed ? (
				<>
					<Lead
						text={COPY_STATE_TEXT.DEADLINE_PASSED}
						detail="It was ready, and its words are kept."
					/>
					<Words words={copy.words} />
				</>
			) : (
				<Lead
					text={COPY_STATE_TEXT.DEADLINE_PASSED}
					detail="Hephaestus did not finish writing it in time."
				/>
			);
		}
		case "WITHHELD": {
			return <Lead text={COPY_STATE_TEXT.WITHHELD} detail={withheldReasonText(copy.reason)} />;
		}
		default: {
			// An open code: a state that a newer server sends and this build does not know.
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
			<div className={UNTRUSTED_MARKDOWN_PROSE}>
				<UntrustedMarkdown>{words.summary}</UntrustedMarkdown>
			</div>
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

function Problems({ problems }: { problems: CopyProblem[] }) {
	if (problems.length === 0) {
		return null;
	}
	return (
		<div className="flex flex-col gap-1">
			<SectionLabel>Problems in the copy</SectionLabel>
			<ul className="flex flex-col gap-1 text-sm">
				{problems.map((problem) => (
					<li key={problem.problemId} className="flex flex-wrap items-center gap-2">
						<span className="min-w-0 break-words">{problem.label}</span>
						{problem.excluded && <Badge variant="outline">Left out</Badge>}
					</li>
				))}
			</ul>
		</div>
	);
}

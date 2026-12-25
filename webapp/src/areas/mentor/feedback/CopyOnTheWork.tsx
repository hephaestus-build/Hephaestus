import { useState } from "react";

import { ConfirmDialog } from "@/components/common/ConfirmDialog";
import { InlineLink } from "@/components/common/InlineLink";
import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { SectionLabel } from "@/components/common/SectionLabel";
import { UNTRUSTED_MARKDOWN_PROSE, UntrustedMarkdown } from "@/components/common/UntrustedMarkdown";
import { useNow } from "@/components/common/use-now";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDayTime } from "@/lib/dates";

import {
	COPY_CHECKABLE_TEXT,
	COPY_STATE_TEXT,
	COPY_TITLE,
	copyEditText,
	type CopyOnTheWork as CopyOnTheWorkData,
	type CopyProblem,
	type CopyWords,
	noteLocation,
	stagedDeadlineText,
	UNKNOWN_COPY_STATE_TEXT,
	withheldReasonText,
	withdrawnText,
} from "@/components/practice-vocabulary/copy-on-the-work";
import {
	COMMAND_PREVIEW,
	PAGE_KEEPS_FEEDBACK,
	RESTORE_COPY,
	commandLabel,
	type CopyCommandChoice,
	type CopyCommandOutcome,
	type CopyCommands,
	outcomeText,
	pendingText,
	CHECKING_TEXT,
	SENDING_TEXT,
	problemPreview,
	stillOffered,
} from "./copy-commands";

type CopyCard = CopyOnTheWorkData & CopyCommands;

export interface CopyOnTheWorkProps {
	/** The card read of one piece of the person's own feedback. */
	state: PanelState<{ copy: CopyCard }>;
	/** What the last confirmation came back with, when it changed nothing. */
	outcome?: CopyCommandOutcome;
	/**
	 * A confirmation is on its way, and the card read that follows it has not come back. The card
	 * offers no command meanwhile: what it offers may be what the confirmation is about to change.
	 */
	sending?: boolean;
	/**
	 * The card is read again after a command, and what it shows may be out of date. It says so, and
	 * offers no command until the read has come back.
	 */
	checking?: boolean;
	/** The command that runs is in a state that this build does not know; the card then says only that it runs. */
	commandUnknown?: boolean;
	/**
	 * The card shows only its copy, because the page no longer shows the feedback. The section shows
	 * none of the copy's words or problems, which the card read does not carry, and says nothing of
	 * the page keeping the feedback.
	 */
	copyOnly?: boolean;
	/**
	 * Called once the person confirms a command after its preview, with the card's revision that the
	 * preview showed.
	 */
	onConfirm: (choice: CopyCommandChoice, revision: string) => void;
}

/**
 * The copy on the work of one piece of feedback, on its owner's practice page: what state it is in,
 * its exact words, the problems it states, and the commands that apply now. Every value comes from
 * the card read; nothing here derives a state or a command. Each command shows what it does and its
 * reverse before the person confirms it.
 */
export function CopyOnTheWork({
	state,
	outcome,
	sending = false,
	checking = false,
	commandUnknown = false,
	copyOnly = false,
	onConfirm,
}: CopyOnTheWorkProps) {
	return (
		// Named, and with no heading of its own: the control that opened it says the same words.
		<section aria-label={COPY_TITLE} className="flex flex-col gap-3">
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
			{state.status === "ready" && (
				<ReadyCopy
					copy={state.copy}
					outcome={outcome}
					sending={sending}
					checking={checking}
					commandUnknown={commandUnknown}
					copyOnly={copyOnly}
					onConfirm={onConfirm}
				/>
			)}
		</section>
	);
}

/** The card read found none for this feedback, such as feedback about a document. */
export function NoCopyOnTheWork() {
	return <p className="text-sm">{COPY_STATE_TEXT.NONE}</p>;
}

function ReadyCopy({
	copy,
	outcome,
	sending,
	checking,
	commandUnknown,
	copyOnly,
	onConfirm,
}: {
	copy: CopyCard;
	sending: boolean;
	checking: boolean;
	commandUnknown: boolean;
	copyOnly: boolean;
} & Pick<CopyOnTheWorkProps, "outcome" | "onConfirm">) {
	const [previewed, setPreviewed] = useState<{
		choice: CopyCommandChoice;
		revision: string;
	} | null>(null);
	const { pendingCommand, allowedCommands, revision } = copy;
	const choose = (chosen: CopyCommandChoice) => setPreviewed({ choice: chosen, revision });
	// A newer read can take the chosen command away, such as when another command started, or change
	// a row the preview described: its preview closes, so it can no longer be confirmed. Derived in
	// render, as the dialog's own state is.
	if (
		previewed !== null &&
		(sending ||
			checking ||
			previewed.revision !== revision ||
			!stillOffered(copy, "problems" in copy ? copy.problems : [], previewed.choice))
	) {
		setPreviewed(null);
	}
	const choice = previewed?.choice ?? null;
	const idle = pendingCommand === undefined && !sending && !checking;
	let status = "";
	if (sending) {
		status = SENDING_TEXT;
	} else if (checking) {
		// Ahead of a listed command: the card is out of date, so that command may have ended.
		status = CHECKING_TEXT;
	} else if (pendingCommand !== undefined) {
		status = pendingText(commandUnknown ? "" : pendingCommand.command, copyOnly);
	}
	return (
		<>
			<CopyBody copy={copy} copyOnly={copyOnly} onChoose={idle ? choose : undefined} />
			{/* Mounted empty and kept in the accessibility tree (hidden visually, not removed), so a screen
			    reader announces the text when a command starts. */}
			<p role="status" className="text-sm text-muted-foreground empty:sr-only">
				{status}
			</p>
			{outcome !== undefined && (
				<Alert variant="warning">
					<AlertDescription>{outcomeText(outcome)}</AlertDescription>
				</Alert>
			)}
			{idle && allowedCommands.length > 0 && (
				<div className="flex flex-wrap gap-2">
					{allowedCommands.map((command) => (
						<Button key={command} variant="outline" onClick={() => choose({ command })}>
							{commandLabel(command, copyOnly)}
						</Button>
					))}
				</div>
			)}
			<ConfirmDialog
				subject={choice}
				title={(chosen) => previewOf(copy, chosen, copyOnly).title}
				description={(chosen) => <CommandPreview copy={copy} choice={chosen} copyOnly={copyOnly} />}
				details={(chosen) =>
					chosen.command === "POST_EXACT" && "words" in copy && !copyOnly ? (
						<Words words={copy.words} />
					) : null
				}
				confirmLabel={(chosen) => previewOf(copy, chosen, copyOnly).confirm}
				confirmVariant={(chosen) => (chosen.command === "WITHDRAW" ? "destructive" : "default")}
				onConfirm={(confirmed) => onConfirm(confirmed, previewed?.revision ?? revision)}
				onClose={() => setPreviewed(null)}
			/>
		</>
	);
}

function previewOf(copy: CopyCard, choice: CopyCommandChoice, copyOnly: boolean) {
	if (choice.command === "EXCLUDE_PROBLEM" || choice.command === "INCLUDE_PROBLEM") {
		return problemPreview(choice.command, copy.copyState === "POSTED");
	}
	const preview =
		choice.command === "POST_EXACT" && copyOnly
			? RESTORE_COPY.preview
			: COMMAND_PREVIEW[choice.command];
	return {
		...preview,
		result:
			choice.command === "WITHDRAW" && !copyOnly
				? `${preview.result} ${PAGE_KEEPS_FEEDBACK}`
				: preview.result,
		confirm: commandLabel(choice.command, copyOnly),
	};
}

/** What a command acts on, from the card's own fields. */
function previewScope(copy: CopyCard, choice: CopyCommandChoice): string | undefined {
	if (choice.command === "EXCLUDE_PROBLEM" || choice.command === "INCLUDE_PROBLEM") {
		return "problems" in copy
			? copy.problems.find(({ problemId }) => problemId === choice.problemId)?.label
			: undefined;
	}
	if (choice.command === "WITHDRAW" && "copies" in copy) {
		const count = copy.copies.length;
		return `${count === 1 ? "1 copy" : `${count} copies`} on ${copy.item.label}.`;
	}
	return `On ${copy.item.label}.`;
}

/** The scope of a command, then its result and its reverse. */
function CommandPreview({
	copy,
	choice,
	copyOnly,
}: {
	copy: CopyCard;
	choice: CopyCommandChoice;
	copyOnly: boolean;
}) {
	const { result, reverse } = previewOf(copy, choice, copyOnly);
	const scope = previewScope(copy, choice);
	return (
		<span className="flex flex-col gap-2">
			{scope !== undefined && <span className="font-medium break-words">{scope}</span>}
			<span>{result}</span>
			<span>{reverse}</span>
		</span>
	);
}

function CopyBody({
	copy,
	copyOnly,
	onChoose,
}: {
	copy: CopyCard;
	/** The card shows only its copy: no words, no problems, and nothing of the page keeping the feedback. */
	copyOnly: boolean;
	/** Absent while a command runs: nothing else applies then. */
	onChoose?: (choice: CopyCommandChoice) => void;
}) {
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
					{!copyOnly && <Problems problems={copy.problems} onChoose={onChoose} />}
				</>
			);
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
					{!copyOnly && <Problems problems={copy.problems} onChoose={onChoose} />}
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
					{!copyOnly && <Problems problems={copy.problems} onChoose={onChoose} />}
				</>
			);
		}
		case "WITHDRAWN": {
			const taken = `Taken off ${at(copy.withdrawnAt)}.`;
			return (
				<>
					<Lead
						text={withdrawnText(copy.withdrawnBy)}
						detail={copyOnly ? taken : `${taken} ${PAGE_KEEPS_FEEDBACK}`}
					/>
					{!copyOnly && <Words words={copy.words} />}
				</>
			);
		}
		case "DEADLINE_PASSED": {
			if (copyOnly) {
				return <Lead text={COPY_STATE_TEXT.DEADLINE_PASSED} />;
			}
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

function Problems({
	problems,
	onChoose,
}: {
	problems: CopyProblem[];
	onChoose?: (choice: CopyCommandChoice) => void;
}) {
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
						{onChoose !== undefined && problem.exclusionAllowed && (
							<Button
								size="sm"
								variant="outline"
								aria-label={`${problem.excluded ? "Include again" : "Exclude"}: ${problem.label}`}
								onClick={() =>
									onChoose({
										command: problem.excluded ? "INCLUDE_PROBLEM" : "EXCLUDE_PROBLEM",
										problemId: problem.problemId,
									})
								}
							>
								{problem.excluded ? "Include again" : "Exclude"}
							</Button>
						)}
					</li>
				))}
			</ul>
		</div>
	);
}

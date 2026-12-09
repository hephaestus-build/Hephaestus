import { Link } from "@tanstack/react-router";

import type {
	ConversationAnswerRef,
	ConversationAnswerUse,
	ConversationUsedSource,
} from "@tumaet/hephaestus-sdk/generated/types.gen";
import { definitionFor } from "@/components/common/status-def";

import { AnswerUseDisclosure, UseGroup } from "./AnswerUseDisclosure";

/** The documents that Hephaestus prepares about the person's work, in the person's terms. */
const DOCUMENT_LABELS: Readonly<Record<string, string>> = {
	USER: "Counts of your work this week and last week",
	WORKSPACE: "Issues assigned to you and reviews you owe",
	RECENT_AUTHORED_WORK: "Your recent pull requests and issues",
	ACTIVITY: "What you did in the last 14 days",
	MERGE_READINESS: "Your open pull requests in detail",
	REVIEW_ATTEMPTS: "Practice review runs on your work",
	RESULTS_HISTORY: "Observations of your work",
	DELIVERED_FEEDBACK: "Practice feedback delivered to you",
	PREPARED_CONVERSATION_FEEDBACK: "Practice feedback prepared for this conversation",
	PRACTICE_PROFILE: "Your Practice profile",
	PRACTICE_CATALOG: "The workspace’s practices and their guidance",
	SLACK_CONVERSATIONS: "Slack threads you took part in",
	OUTLINE_DOCS: "Team documentation",
	WEEKLY_DIGEST: "This weekly digest",
};

function times(count: number, one: string, many: string): string {
	return count === 1 ? one : `${count} ${many}`;
}

/** The name of a known document. Any other string, from a newer server or not, gets the neutral name. */
function documentLabel(document: string | undefined, count: number): string {
	const known =
		document !== undefined && Object.hasOwn(DOCUMENT_LABELS, document)
			? DOCUMENT_LABELS[document]
			: undefined;
	return (
		known ?? times(count, "Another document about your work", "other documents about your work")
	);
}

/**
 * Sources of one kind in words: never a tool, a path or a repository name, because a name could outlive the person's
 * access. A kind that this build does not know is "Other sources".
 */
export function usedSourceLabel(source: ConversationUsedSource): string {
	switch (source.kind) {
		case "CONTEXT_DOCUMENT": {
			return documentLabel(source.document, source.count);
		}
		case "REPOSITORY": {
			return times(source.count, "One repository", "repositories");
		}
		case "FILES": {
			return times(source.count, "One file", "files");
		}
		case "COMMAND": {
			return times(source.count, "One command", "commands");
		}
		case "CONVERSATION_SEARCH": {
			return times(source.count, "A search of earlier messages", "searches of earlier messages");
		}
		default: {
			return "Other sources";
		}
	}
}

/**
 * Each kind of source in fixed words. The wire carries no name for a source yet, and a source that is gone never shows
 * the name it had. A kind that this build does not know is "A source".
 */
const REF_LINES: Readonly<Record<string, string>> = {
	GOAL: "Your goal",
	WORK_ITEM: "A version of your work",
	OBSERVATION: "An observation of your work",
	ADVICE: "Practice feedback",
	PROBLEM: "A problem in your work",
	DECISION: "A team decision",
	MESSAGE: "An earlier message",
};

function refLine(ref: ConversationAnswerRef): string {
	if (ref.kind === "GOAL" && !ref.available) {
		// Only Forget makes the goal unavailable.
		return "A goal that you have since forgotten";
	}
	const line = definitionFor(REF_LINES, ref.kind, "A source");
	return ref.available ? line : `${line}, no longer available`;
}

/** The sources in the order the answer first used them. The goal links to where the person keeps it. */
function Sources({ refs }: { refs: readonly ConversationAnswerRef[] }) {
	return (
		<section className="flex flex-col gap-1" aria-label="Sources">
			<p className="font-medium text-foreground">Sources</p>
			<ul className="list-disc pl-5 text-muted-foreground">
				{refs.map((ref, index) => (
					// The list is ordered by first use and can name one kind twice, so its position is its identity.
					<li key={index} className="break-words">
						{ref.kind === "GOAL" && ref.available ? (
							<Link to="/our-work" className="underline underline-offset-3 hover:text-foreground">
								{refLine(ref)}
							</Link>
						) : (
							refLine(ref)
						)}
					</li>
				))}
			</ul>
		</section>
	);
}

function closingLine(used: ConversationAnswerUse): string {
	const also = used.askedFromPage
		? "this conversation and the page you asked from"
		: "this conversation";
	if (used.refs.length === 0 && used.read.length === 0 && used.couldNotCheck.length === 0) {
		return `Hephaestus opened nothing beyond ${also}.`;
	}
	return `This list shows what Hephaestus opened, not everything that it read. It also read ${also}.`;
}

export interface AnswerUseProps {
	used: ConversationAnswerUse;
	/** When the answer was written, to the second. */
	answeredAt: Date;
	/** The answer's words; their opening and close tell this disclosure apart from the others on the page. */
	text: string;
}

/**
 * What Hephaestus used for one answer (ADR 0157 decision 8), closed until the person opens it. The server derives it
 * from rows; nothing here is model text. It never claims to be complete: every answer also read the conversation.
 */
export function AnswerUse({ used, answeredAt, text }: AnswerUseProps) {
	return (
		<AnswerUseDisclosure answeredAt={answeredAt} text={text}>
			{used.refs.length > 0 && <Sources refs={used.refs} />}
			{used.cited && (
				<UseGroup
					title="Cited"
					items={["The observations, problems and feedback that this answer links to"]}
				/>
			)}
			{used.recorded ? (
				<>
					{used.read.length > 0 && <UseGroup title="Read" items={used.read.map(usedSourceLabel)} />}
					{used.couldNotCheck.length > 0 && (
						<UseGroup title="Could not check" items={used.couldNotCheck.map(usedSourceLabel)} />
					)}
					<p className="text-muted-foreground">{closingLine(used)}</p>
				</>
			) : (
				<p className="text-muted-foreground">Hephaestus did not record what this answer used.</p>
			)}
		</AnswerUseDisclosure>
	);
}

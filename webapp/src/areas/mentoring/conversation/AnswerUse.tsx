import { Link } from "@tanstack/react-router";

import type {
	ConversationAnswerRef,
	ConversationAnswerUse,
	ConversationUsedSource,
} from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";

import {
	AnswerUseDisclosure,
	UseGroup,
} from "@/components/patterns/conversation/AnswerUseDisclosure";

function times(count: number, one: string, many: string): string {
	return count === 1 ? one : `${count} ${many}`;
}

/**
 * Sources of one kind in words: never a tool, a path or a repository name, because a name could outlive the person's
 * access. A kind that this build does not know is "Other sources".
 */
export function usedSourceLabel(source: ConversationUsedSource): string {
	switch (source.kind) {
		case "REPOSITORY": {
			return times(source.count, "One repository", "repositories");
		}
		case "FILES": {
			return times(source.count, "One file", "files");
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
	MESSAGE: "An earlier message",
};

function refLine(ref: ConversationAnswerRef): string {
	if (ref.kind === "GOAL" && !ref.available) {
		// Only a deletion makes the goal unavailable.
		return "A goal that you have since deleted";
	}
	const line = definitionFor(REF_LINES, ref.kind, "A source");
	return ref.available ? line : `${line}, no longer available`;
}

/** The sources in the order the answer first used them. The goal links to where the person keeps it. */
function Sources({ refs }: { refs: readonly ConversationAnswerRef[] }) {
	return (
		<section className="flex flex-col gap-1" aria-label="Sources">
			<p className="font-medium text-foreground">Sources</p>
			<ul className="list-disc ps-5 text-muted-foreground">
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
	if (used.refs.length === 0 && used.read.length === 0 && used.couldNotCheck.length === 0) {
		return "Hephaestus opened nothing beyond this conversation.";
	}
	return "This list shows what Hephaestus opened, not everything that it read. It also read this conversation.";
}

export interface AnswerUseProps {
	/** What the server recorded for this answer, including any sources it could not check. */
	used: ConversationAnswerUse;
	/** Identify the answer by author, time and position when two answers share a timestamp. */
	subject: string;
}

/**
 * Shows the sources for one answer. A source that is no longer available keeps its kind and loses its name.
 * The record covers what Hephaestus opened in addition to the conversation.
 */
export function AnswerUse({ used, subject }: AnswerUseProps) {
	return (
		<AnswerUseDisclosure subject={subject}>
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

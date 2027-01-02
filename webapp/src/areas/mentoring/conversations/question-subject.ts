import { useNavigate } from "@tanstack/react-router";
import { useState, useSyncExternalStore } from "react";

import type { ConversationSubject } from "@/api/types.gen";

/** What the next question is about: addresses for the server, and the name that the developer sees. */
export interface QuestionSubject {
	about: ConversationSubject;
	label: string;
}

/** The work on the page and in its levels, the newest last. Memory only: a reload starts empty. */
const open = new Map<symbol, { workspaceSlug: string; subject: QuestionSubject }>();
/** The part that the developer chose with Ask Hephaestus, until they send it, take it back or open other work. */
const chosen = new Map<string, QuestionSubject>();
const listeners = new Set<() => void>();

function changed() {
	for (const listener of listeners) {
		listener();
	}
}

function subscribe(onChange: () => void) {
	listeners.add(onChange);
	return () => {
		listeners.delete(onChange);
	};
}

/** Names work as open until the returned function runs. */
export function openSubject(workspaceSlug: string, subject: QuestionSubject) {
	const key = Symbol(subject.label);
	open.set(key, { workspaceSlug, subject });
	chosen.delete(workspaceSlug);
	changed();
	return () => {
		open.delete(key);
		changed();
	};
}

export function chooseSubject(workspaceSlug: string, subject: QuestionSubject | undefined) {
	if (subject === undefined) {
		chosen.delete(workspaceSlug);
	} else {
		chosen.set(workspaceSlug, subject);
	}
	changed();
}

export function subjectOf(workspaceSlug: string): QuestionSubject | undefined {
	let subject = chosen.get(workspaceSlug);
	if (subject === undefined) {
		for (const one of open.values()) {
			if (one.workspaceSlug === workspaceSlug) {
				({ subject } = one);
			}
		}
	}
	return subject;
}

/** Opens the conversation about an item, with the part of it that is open. */
export function useAskAboutItem(workspaceSlug: string): (itemId: string) => void {
	const navigate = useNavigate();
	return (itemId) => {
		// The open work names itself when its answer is here.
		const subject = subjectOf(workspaceSlug);
		chooseSubject(workspaceSlug, subject?.about.itemId === itemId ? subject : undefined);
		void navigate({ to: "/w/$workspaceSlug/conversation", params: { workspaceSlug } });
	};
}

/** What travels with the next question, and how the developer takes it back. */
export interface AskedSubject extends QuestionSubject {
	onRemove: () => void;
}

const addressOf = ({ about }: QuestionSubject) => `${about.itemId} ${about.part ?? ""}`;

/**
 * What the developer chose to ask about, or else the work that is open. A removed one stays away until
 * `onRestore`, and other work that opens meanwhile is offered.
 */
export function useAskedSubject(workspaceSlug: string): {
	subject: AskedSubject | undefined;
	onRestore: () => void;
} {
	const [removed, setRemoved] = useState<string>();
	const subject = useSyncExternalStore(
		subscribe,
		() => subjectOf(workspaceSlug),
		() => undefined,
	);
	return {
		subject:
			subject === undefined || addressOf(subject) === removed
				? undefined
				: {
						...subject,
						onRemove: () => {
							setRemoved(addressOf(subject));
							chooseSubject(workspaceSlug, undefined);
						},
					},
		onRestore: () => setRemoved(undefined),
	};
}

/** The server takes an address of at most this length. A longer one names the item alone. */
const LONGEST_PART = 512;

export function subjectAt(
	itemId: string,
	{ part, revision }: { part?: string; revision?: string | null } = {},
): ConversationSubject {
	return {
		itemId,
		part: part !== undefined && part.length <= LONGEST_PART ? part : undefined,
		revision: revision ?? undefined,
	};
}

/** The name of a part from its address alone, for a message that holds nothing else of it. */
export function partName(part: string): string | undefined {
	const at = part.indexOf(":");
	const id = part.slice(at + 1);
	switch (part.slice(0, at)) {
		case "file": {
			const { path = id, line } =
				/^(?<path>.*?)(?::(?:NEW|OLD):(?<line>\d+))?$/u.exec(id)?.groups ?? {};
			const name = path.split("/").at(-1) ?? path;
			return line === undefined ? name : `${name}:${line}`;
		}
		case "passage": {
			return id;
		}
		case "comment": {
			return "Comment";
		}
		case "message": {
			return "Message";
		}
		case "section": {
			return "Section";
		}
		case "sticky": {
			return "Note";
		}
		case "check": {
			return "Check";
		}
		default: {
			return undefined;
		}
	}
}

/** The fragment of the page of the work that shows the part. */
export function partHash(part: string): string {
	if (part.startsWith("check:")) {
		return "feedback";
	}
	const anchor = part.startsWith("comment:") ? `at:COMMENT:${part.slice(8)}` : part;
	return encodeURI(anchor).replaceAll("#", "%23");
}

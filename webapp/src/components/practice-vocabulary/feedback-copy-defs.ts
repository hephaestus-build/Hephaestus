import {
	CircleAlertIcon,
	CircleCheckIcon,
	CircleDashedIcon,
	EyeOffIcon,
	FileQuestionIcon,
	FileTextIcon,
	LoaderIcon,
	MapPinIcon,
	MessageSquareTextIcon,
	Undo2Icon,
} from "lucide-react";

import type { FeedbackCopy, FeedbackCopyCounts } from "@/api/types.gen";
import { ConversationIcon } from "@/components/icons/concept-icons";

import {
	definitionFor,
	type StatusDef,
	type StatusDefs,
} from "@/components/patterns/status/status-def";
import { andList } from "@/lib/text";

export type FeedbackCopyKind = FeedbackCopy["kind"];
export type FeedbackCopyState = FeedbackCopy["state"];

export const FEEDBACK_COPY_KIND_DEFS = {
	SUMMARY: {
		label: "Summary",
		icon: MessageSquareTextIcon,
		badgeVariant: "outline",
		description: "One comment on the work as a whole, or the card on the practice page.",
	},
	LINE_NOTE: {
		label: "Comment at a place",
		icon: MapPinIcon,
		badgeVariant: "outline",
		description: "Shown beside the part of the work it describes.",
	},
	FILE_NOTE: {
		label: "Comment on a file",
		icon: FileTextIcon,
		badgeVariant: "outline",
		description: "Shown on one file.",
	},
	CHAT_TURN: {
		label: "Conversation answer",
		icon: ConversationIcon,
		badgeVariant: "outline",
		description: "Raised by Hephaestus in an answer in the developer’s conversation.",
	},
} satisfies StatusDefs<string>;

// Unconfirmed writes require provider readback before another write can be attempted.
export const FEEDBACK_COPY_STATE_DEFS: StatusDefs<FeedbackCopyState> = {
	PLANNED: {
		label: "Planned",
		icon: CircleDashedIcon,
		badgeVariant: "secondary",
		description: "Composed and waiting to be written.",
	},
	WRITE_STARTED: {
		label: "Writing",
		icon: LoaderIcon,
		badgeVariant: "warning",
		description:
			"A write to the provider started. Until the provider confirms it, the copy may already appear.",
	},
	POSTED: {
		label: "Posted",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "The provider confirmed the copy.",
	},
	FAILED: {
		label: "Failed",
		icon: CircleAlertIcon,
		badgeVariant: "destructive",
		description: "The write failed before any text appeared.",
	},
	WITHHELD: {
		label: "Withheld",
		icon: EyeOffIcon,
		badgeVariant: "outline",
		description: "A check stopped this copy before it was written.",
	},
	RETRACTED: {
		label: "Retracted",
		icon: Undo2Icon,
		badgeVariant: "outline",
		description: "It was posted, then removed or corrected on the provider.",
	},
};

const COPY_NOT_FOUND_DEF: StatusDef = {
	label: "Not found",
	icon: FileQuestionIcon,
	badgeVariant: "warning",
	description:
		"Hephaestus began to write it, and then did not find it on the work. A person may have removed it, so Hephaestus does not post it again.",
};

/**
 * Whether a write of this copy started, and a complete read of the work then did not find it. The wire has no state
 * for it: the copy is Failed, like one that the provider refused.
 */
export function copyNotFound(
	copy: Pick<FeedbackCopy, "state" | "writeStartedAt" | "readback">,
): boolean {
	return copy.state === "FAILED" && copy.writeStartedAt !== null && copy.readback === "ABSENT";
}

/** The words of one copy on the work. */
export function copyStateDef(
	copy: Pick<FeedbackCopy, "state" | "writeStartedAt" | "readback">,
): StatusDef {
	return copyNotFound(copy)
		? COPY_NOT_FOUND_DEF
		: definitionFor(FEEDBACK_COPY_STATE_DEFS, copy.state);
}

const COUNT_ORDER = [
	["posted", "posted"],
	["writeStarted", "writing"],
	["planned", "planned"],
	["failed", "failed"],
	["withheld", "withheld"],
	["retracted", "retracted"],
] as const satisfies readonly (readonly [keyof FeedbackCopyCounts, string])[];

export function copyCountsSentence(counts: FeedbackCopyCounts): string {
	return COUNT_ORDER.filter(([key]) => counts[key] > 0)
		.map(([key, word]) => `${counts[key]} ${word}`)
		.join(" · ");
}

export function isPartialPackage(counts: FeedbackCopyCounts): boolean {
	return (
		counts.posted > 0 && counts.failed + counts.withheld + counts.planned + counts.writeStarted > 0
	);
}

export const KIND_NOUNS = {
	SUMMARY: ["summary", "summaries"],
	LINE_NOTE: ["comment at a place", "comments at specific places"],
	FILE_NOTE: ["comment on a file", "comments on files"],
	CHAT_TURN: ["conversation answer", "conversation answers"],
} satisfies Record<string, [singular: string, plural: string]>;

export function copyKindsPhrase(copies: readonly Pick<FeedbackCopy, "kind">[]): string {
	const counts = new Map<FeedbackCopyKind, number>();
	for (const { kind } of copies) {
		counts.set(kind, (counts.get(kind) ?? 0) + 1);
	}
	return andList.format(
		[...counts].map(([kind, count]) => {
			const [singular, plural] = definitionFor(KIND_NOUNS, kind, [
				"copy of another kind",
				"copies of another kind",
			]);
			return count === 1 ? `a ${singular}` : `${count} ${plural}`;
		}),
	);
}

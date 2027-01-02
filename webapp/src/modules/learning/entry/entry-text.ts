import type { ReactNode } from "react";
import type { LearningContent } from "@/api/types.gen";

import { hasText } from "@/lib/text";

import { figureDescriptions, MAX_VISUAL_ALT_LENGTH } from "@/modules/learning/entry/page-pictures";

/** The controls of the form, each with its own message. */
export type EntryField =
	| "name"
	| "summary"
	| "doneWhen"
	| "minutes"
	| "source"
	| "webAddress"
	| "place"
	| "page";

/** The id of a control in the form with this `id`, for a message that leads to its field. */
export const entryFieldId = (id: string, field: EntryField) => `${id}-${field}`;

export type EntryErrors = Partial<Record<EntryField, string>>;

/** Why a text cannot be published. */
export interface TextProblem {
	field: EntryField;
	message: string;
	/** For the line beside Publish: what the text still needs. */
	missing: string;
	/** The server does not take this in a draft either. */
	inDraft?: boolean;
}

/** The first problem of each field stands beside it. */
export function errorsOf(problems: readonly TextProblem[]): EntryErrors {
	const errors: EntryErrors = {};
	for (const { field, message } of problems) {
		errors[field] ??= message;
	}
	return errors;
}

/** The text in the form. */
export interface EditableText extends LearningContent {
	/** The text points to work that this admin cannot open, so the server left the place out. A save keeps it. */
	placeHidden?: boolean | undefined;
}

export interface EntryFieldsProps {
	id: string;
	value: EditableText;
	onChange: (value: EditableText) => void;
	errors: EntryErrors;
	/** The stored text has such a hidden place, so the admin can go back to it after another address. */
	placeCanStay?: boolean;
}

/** What one kind of entry adds to the name and the summary. */
export interface EntryKindText {
	/** The fields between the summary and the page. */
	fields?: (props: EntryFieldsProps) => ReactNode;
	/** What those fields still need, in their order. */
	problems?: (content: EditableText) => TextProblem[];
	/** Whether the text has a page of its own. */
	page: (content: LearningContent) => "NEEDED" | "OPTIONAL" | "NONE";
}

/** The description that a new picture line starts with. The admin replaces it before publishing. */
export const PICTURE_PLACEHOLDER = "Describe the picture";

/** Why the text cannot be published, in the order of the fields. */
export function textProblems(content: EditableText, kind: EntryKindText): TextProblem[] {
	const problems: TextProblem[] = [];
	if (!hasText(content.name)) {
		problems.push({ field: "name", message: "Enter a name.", missing: "a name", inDraft: true });
	}
	if (!hasText(content.summary)) {
		problems.push({
			field: "summary",
			message: "Enter a summary.",
			missing: "a summary",
		});
	}
	problems.push(...(kind.problems?.(content) ?? []));
	const page = content.page ?? "";
	if (kind.page(content) === "NEEDED" && !hasText(page)) {
		problems.push({
			field: "page",
			message: "Write the page. Members open it to read it.",
			missing: "a page",
		});
	}
	for (const { fileName } of content.pictures) {
		const problem = pictureProblem(figureDescriptions(page, fileName), fileName);
		if (problem !== undefined) {
			problems.push({ field: "page", ...problem });
		}
	}
	return problems;
}

/** `descriptions` are as Markdown reads them: text in a code example is no picture line. */
function pictureProblem(
	descriptions: readonly string[],
	fileName: string,
): Omit<TextProblem, "field"> | undefined {
	if (descriptions.length === 0) {
		return {
			message: `Show ${fileName} in the page with a description, or remove it.`,
			missing: `a place in the page for ${fileName}`,
		};
	}
	if (descriptions.includes("")) {
		return {
			message: `Say what ${fileName} shows in each place where the page shows it.`,
			missing: `a description of ${fileName}`,
		};
	}
	if (descriptions.includes(PICTURE_PLACEHOLDER)) {
		return {
			message: `Replace “${PICTURE_PLACEHOLDER}” with what ${fileName} shows.`,
			missing: `a description of ${fileName}`,
		};
	}
	return descriptions.some(({ length }) => length > MAX_VISUAL_ALT_LENGTH)
		? {
				message: `Shorten the description of ${fileName} to ${MAX_VISUAL_ALT_LENGTH} characters.`,
				missing: `a shorter description of ${fileName}`,
			}
		: undefined;
}

import type { LearningContent } from "@/api/types.gen";
import type { EntryKindText, TextProblem } from "@/modules/learning/entry/entry-text";
import { type PlaceAddresses, ResourceFields } from "./ResourceFields";

/** A practice is what the team works by, so its words are always written here. */
export const practiceText: EntryKindText = { page: () => "NEEDED" };

/** The server's rule: https, and no sign-in name in the address. */
const WEB_ADDRESS = /^https:\/\/[^\s/?#@]+(?:[/?#]\S*)?$/u;

function sourceProblems({ source, webAddress, place }: LearningContent): TextProblem[] {
	if (source === "WEB" && webAddress === null) {
		return [{ field: "webAddress", message: "Enter the web address.", missing: "a web address" }];
	}
	if (source === "WEB" && webAddress !== null && !WEB_ADDRESS.test(webAddress)) {
		return [
			{
				field: "webAddress",
				message: "Enter a whole address that starts with https://.",
				missing: "a web address that starts with https://",
				inDraft: true,
			},
		];
	}
	return source === "ITEM" && place === null
		? [
				{
					field: "place",
					message: "Paste the address of an issue, a change, a document or a message here.",
					missing: "the address of the work",
				},
			]
		: [];
}

const sourced = {
	problems: sourceProblems,
	page: ({ source }) => (source === "PAGE" ? "NEEDED" : "NONE"),
} satisfies EntryKindText;

/** A guide, an example or a case. */
export const resourceText = (places: PlaceAddresses): EntryKindText => ({
	...sourced,
	fields: (props) => <ResourceFields {...props} places={places} />,
});

/** The same for the catalog of the instance, which has no work of its own to point at. */
export const resourceTextWithoutWork: EntryKindText = {
	...sourced,
	fields: (props) => <ResourceFields {...props} />,
};

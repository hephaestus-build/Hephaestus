import { hasText } from "@/lib/text";

import { MAX_MINUTES } from "@/modules/learning/entry/entry-limits";
import type { EntryKindText } from "@/modules/learning/entry/entry-text";
import { ActivityFields } from "./ActivityFields";

const isMinutes = (minutes: number) =>
	Number.isInteger(minutes) && minutes >= 1 && minutes <= MAX_MINUTES;

export const activityText: EntryKindText = {
	fields: (props) => <ActivityFields {...props} />,
	problems: ({ doneWhen, minutes }) => [
		...(hasText(doneWhen)
			? []
			: [
					{
						field: "doneWhen" as const,
						message: "Say how someone notices that it worked.",
						missing: "a “Done when”",
					},
				]),
		...(minutes === null || isMinutes(minutes)
			? []
			: [
					{
						field: "minutes" as const,
						message: `Enter whole minutes from 1 to ${MAX_MINUTES}, or leave it empty.`,
						missing: "a time in whole minutes",
						inDraft: true,
					},
				]),
	],
	page: () => "OPTIONAL",
};

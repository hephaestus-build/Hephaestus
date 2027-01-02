import type { ItemRef, OwnFeedbackRef } from "@/api/types.gen";
import { daysBefore } from "@/stories/story-clock";

import { pullRequest } from "./review-items";

const request = pullRequest(902);

/** The work that the example feedback is about. */
export const reviewedPullRequest = {
	...request,
	reference: {
		...request.reference,
		title: "Move the practice loader into the catalogue package",
	},
} satisfies ItemRef;

export function ownFeedback(id: string, fields: Partial<OwnFeedbackRef> = {}): OwnFeedbackRef {
	return {
		id,
		destination: "ON_WORK",
		state: "DELIVERED",
		deliveredAt: daysBefore(2),
		copies: [],
		...fields,
	};
}

export const detailFeedback = ownFeedback("00000000-0000-0000-0000-000000000103", {
	copies: [
		{
			id: "00000000-0000-0000-0000-0000000001c1",
			kind: "SUMMARY",
			externalUrl: `${request.reference.url ?? ""}#issuecomment-2481902`,
			postedAt: daysBefore(2),
		},
		{
			id: "00000000-0000-0000-0000-0000000001c2",
			kind: "LINE_NOTE",
			externalUrl: `${request.reference.url ?? ""}#discussion_r2481903`,
			postedAt: daysBefore(2),
		},
	],
});

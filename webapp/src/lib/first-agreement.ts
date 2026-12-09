import type {
	AnswerFirstAgreementRequest,
	CheckIn,
	ConversationEntry,
	CreateCheckInRequest,
} from "@tumaet/hephaestus-sdk/generated/types.gen";

/**
 * One choice that the first agreement card offers. The goal item (#4991) and the initiative level
 * item each join as one more kind.
 */
export interface FirstAgreementItem {
	kind: "weekly-reflection";
	/** When it comes, if the person saves it. */
	schedule: Pick<CreateCheckInRequest, "weekday" | "localTime" | "timeZone">;
}

/**
 * When the weekly reflection comes if the person saves it: late on the last workday, in the browser's
 * zone. The person moves it in the check-ins section on Our work.
 */
const REFLECTION_SCHEDULE = { weekday: "FRIDAY", localTime: "16:00" } as const;

/**
 * The items whose condition holds now, in the card's order. The goal item (#4991) and the initiative
 * level item (contact settings) each join here as one more entry.
 */
export function offeredFirstAgreementItems({
	checkIns,
	timeZone,
}: {
	checkIns: readonly CheckIn[];
	timeZone: string;
}): FirstAgreementItem[] {
	const items: FirstAgreementItem[] = [];
	// A stopped check-in is final and a new one is its reverse, so only a running reflection rules the
	// offer out. A goal follow-up is another kind of check-in.
	const reflecting = checkIns.some(
		(checkIn) => !checkIn.aboutGoal && (checkIn.state === "ACTIVE" || checkIn.state === "PAUSED"),
	);
	if (!reflecting) {
		items.push({ kind: "weekly-reflection", schedule: { ...REFLECTION_SCHEDULE, timeZone } });
	}
	return items;
}

/**
 * The person's first useful interaction (ADR 0157 decision 15): an answer that they marked Helpful.
 * Only a stored answer takes a vote, so the answer is complete before the card can show.
 */
export function hadUsefulInteraction(entries: readonly ConversationEntry[]): boolean {
	return entries.some(
		(entry) => entry.kind === "ANSWER" && !entry.deleted && entry.vote === "HELPFUL",
	);
}

/** When a weekly reflection comes, such as "every Friday at 16:00 (Europe/Berlin)". */
export function cadenceText({
	weekday,
	localTime,
	timeZone,
}: FirstAgreementItem["schedule"]): string {
	return `every ${weekday.charAt(0)}${weekday.slice(1).toLowerCase()} at ${localTime} (${timeZone})`;
}

/** The one request that saves the ticked items: each kind sets its own field, and `{}` is Not now. */
export function answerOf(accepted: readonly FirstAgreementItem[]): AnswerFirstAgreementRequest {
	const answer: AnswerFirstAgreementRequest = {};
	for (const item of accepted) {
		// The weekly reflection is the only kind so far; the next kind brings a switch on `kind`.
		answer.weeklyReflection = item.schedule;
	}
	return answer;
}

import type { FeedbackReceipt, MyProductFeedback } from "@/api/types.gen";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

/**
 * The wording for the choice about public GitHub issues. `detail` is the approved disclosure.
 * The operator's privacy notice names the model provider, so the screens say "An AI model".
 */
export const SHARING_COPY = {
	label: "Post as a public GitHub issue",
	detail:
		"Hephaestus removes personal details it finds, but it can miss some. Anyone can read a public issue, and copies can remain after you remove it.",
	makePrivate:
		"Move this issue to the private repository? It disappears from public view. Copies made while it was public can remain.",
} as const;

/** What a report says while silent mode keeps it from GitHub. */
export const SILENT_MODE_WAIT =
	"Silent mode is on, so nothing goes to GitHub. Hephaestus files this report when an admin turns silent mode off.";

/**
 * The server sends why a report is not public as a few words (`FilingReason.words`). Each known
 * reason gets a sentence the person can read; an unknown one is still shown, never dropped.
 */
const REASON_SENTENCES: Record<string, string> = {
	"opted out": "It is not marked public, so it stays private.",
	security: "It may be about a security problem, so it stays private.",
	redaction: "Hephaestus removed details from it, so it stays private.",
	"about a person": "It is about a person, so it stays private.",
	"low confidence": "A check could not confirm an actionable public issue, so it stays private.",
	abuse: "A check flagged its wording, so it stays private.",
	"no draft": "No issue could be drafted from it, so it stays private.",
	"destination changed":
		"Where reports go changed while it waited, so it is saved for the admins of this instance.",
	"destination unavailable":
		"We could not reach the repository, so it is saved for the admins of this instance, who can try again.",
	"GitHub refused it":
		"GitHub refused it, so it is saved for the admins of this instance, who can try again.",
};

/**
 * @param allowPublic the reporter allows a public issue now. The reason "opted out" was recorded when
 *     the report was routed, so a later Allow a public issue makes its sentence untrue.
 */
export function reasonSentence(reason: string, allowPublic = false): string {
	if (reason === "opted out" && allowPublic) {
		return "It stays private unless a maintainer publishes it.";
	}
	return REASON_SENTENCES[reason] ?? `It stays private: ${reason}.`;
}

/** What redaction took out, as a line the person can check. */
export function removedLine(removed: string): string {
	return `Removed: ${removed}`;
}

/**
 * What the toast says right after Send: the route the server took, so that nothing looks lost. Your
 * reports then shows the switch for a public issue, or says why a report must stay private.
 *
 * @param canGoPublic the instance has a public repository
 */
export function receiptLine(route: FeedbackReceipt["route"], canGoPublic: boolean): string {
	switch (route) {
		case "PUBLIC": {
			return "Your report is saved. It can become a public GitHub issue after the checks pass.";
		}
		case "PRIVATE": {
			return canGoPublic
				? `Your report will become a private GitHub issue for the Hephaestus maintainers. To request a public issue, open “${PAGE_LABELS["feedback-history"]}”.`
				: "Your report is saved. It becomes a private GitHub issue for the Hephaestus maintainers.";
		}
		case "ADMINS": {
			return "It is saved for the admins of this instance. It is not on GitHub.";
		}
	}
}

/** A change the person makes to one of their reports; each control waits out the one in flight. */
export type ProductFeedbackAction = "keep-private" | "edit" | "make-private" | "allow-public";

/** States in which the report can still change on its own, so a confirmation keeps reading it. */
export function isSettling(state: MyProductFeedback["state"]): boolean {
	return state === "DRAFTING" || state === "HELD" || state === "FILING";
}

/** "in about 4 minutes", counted down from the time the hold ends. */
export function holdCountdown(filedAfter: Date, now: number): string {
	const minutes = Math.ceil((filedAfter.getTime() - now) / 60_000);
	if (minutes <= 0) {
		return "in less than a minute";
	}
	return minutes === 1 ? "in about 1 minute" : `in about ${minutes} minutes`;
}

const CLOSED_AS: Record<string, string> = {
	completed: "done",
	not_planned: "not planned",
	duplicate: "duplicate",
};

export function closedAs(value: string): string {
	return CLOSED_AS[value] ?? value.replaceAll("_", " ");
}

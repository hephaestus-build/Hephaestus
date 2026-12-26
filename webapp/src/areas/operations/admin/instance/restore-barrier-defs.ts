import {
	BanIcon,
	CircleCheckIcon,
	FileQuestionIcon,
	HourglassIcon,
	MapPinIcon,
	Repeat2Icon,
	SendIcon,
	ShieldQuestionIcon,
} from "lucide-react";

import type { StatusDefs } from "@/components/common/status-def";

/** What the check after a restore found for one held send. */
export const RESTORE_OUTCOME_DEFS = {
	PENDING: {
		label: "Waiting for its check",
		icon: HourglassIcon,
		badgeVariant: "secondary",
		description: "Hephaestus does not yet know whether it took effect.",
	},
	FOUND: {
		label: "Already done",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "It took effect, so Hephaestus will not do it again.",
	},
	LOCATED: {
		label: "Finishes after the hold",
		icon: MapPinIcon,
		badgeVariant: "outline",
		description:
			"There may be more to do. When the hold ends, Hephaestus completes what it still can. Silent mode can delay or stop it.",
	},
	ABSENT: {
		label: "Continues after the hold",
		icon: SendIcon,
		badgeVariant: "outline",
		description:
			"The check did not find that it took effect. When the hold ends, Hephaestus decides whether to do it. Silent mode can delay or stop it.",
	},
	REPEATS: {
		label: "Safe to repeat",
		icon: Repeat2Icon,
		badgeVariant: "secondary",
		description:
			"Doing it twice does no harm. When the hold ends, Hephaestus decides whether to do it. Silent mode can delay or stop it.",
	},
	SUPPRESSED: {
		label: "Will not be sent",
		icon: BanIcon,
		badgeVariant: "warning",
		description: "No check can tell whether it went out, so Hephaestus will not send it.",
	},
	UNPROVEN: {
		label: "Not proven",
		icon: ShieldQuestionIcon,
		badgeVariant: "warning",
		description: "No check proved whether it took effect, so Hephaestus will not do it.",
	},
	NOT_DECODED: {
		label: "Unreadable",
		icon: FileQuestionIcon,
		badgeVariant: "outline",
		description:
			"The version of Hephaestus that held it could not read it. It waits for one that can.",
	},
} satisfies StatusDefs<string>;

/** What a held send would do, in the words of the person who reads the list. */
export const RESTORE_SEND_KIND_LABELS = {
	EMAIL: "Email",
	FILE_ISSUE: "Product feedback issue",
	DELIVER_FEEDBACK: "Feedback on the work",
	REVIEW_COMMAND_REPLY: "Answer to a review command",
	EDIT_FEEDBACK: "Feedback correction",
	RETRACT_FEEDBACK: "Feedback removed or put back",
	RESOLVE_FEEDBACK_THREAD: "Feedback thread resolved or reopened",
	SLACK_POST: "Slack reply, or its removal",
	SLACK_NOTICE: "Slack direct message",
	MENTOR_EFFECT: "Mentor post in Slack, or its removal",
	SLACK_JOIN: "Slack channel join",
	SLACK_CONSENT: "Slack channel announcement",
	PUBLISH_REPORT: "Public product feedback issue",
	CLEANUP_ISSUE: "Product feedback issue cleanup",
	TRANSFER_ISSUE: "Product feedback issue move",
} satisfies Record<string, string>;

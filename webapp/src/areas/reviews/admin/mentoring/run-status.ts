import {
	ArrowRightIcon,
	HourglassIcon,
	RepeatIcon,
	ShieldOffIcon,
	TimerOffIcon,
} from "lucide-react";

import type { MentoringRunStatus } from "@/api/types.gen";
import type { StatusDefs } from "@/components/patterns/status/status-def";
import { OWN_REVIEW_STATUS_DEFS as review } from "@/components/practice-vocabulary/review-status-defs";

export const MENTORING_RUN_STATUS = {
	QUEUED: { ...review.QUEUED, description: "The run is waiting to start." },
	RUNNING: { ...review.RUNNING, description: "The run is in progress." },
	COMPLETED: { ...review.COMPLETE, description: "The run finished its work." },
	HANDED_OFF: {
		label: "Continued in another run",
		icon: ArrowRightIcon,
		badgeVariant: "secondary",
		description: "Another run took over the work.",
	},
	CANCELLED: { ...review.CANCELLED, description: "The run stopped before it finished." },
	FAILED: { ...review.FAILED, description: "An error stopped the run." },
	ATTEMPTS_EXHAUSTED: {
		label: "Failed after retries",
		icon: RepeatIcon,
		badgeVariant: "destructive",
		description: "The run reached its retry limit.",
	},
	NOT_STARTED: {
		label: "Waited too long",
		icon: HourglassIcon,
		badgeVariant: "destructive",
		description: "The run missed its start deadline.",
	},
	DEADLINE: {
		label: "Timed out",
		icon: TimerOffIcon,
		badgeVariant: "destructive",
		description: "The run reached its time limit.",
	},
	AUTHORITY_CHANGED: {
		label: "Stopped after access changed",
		icon: ShieldOffIcon,
		badgeVariant: "outline",
		description: "The run lost access it needed to continue.",
	},
} satisfies StatusDefs<MentoringRunStatus>;

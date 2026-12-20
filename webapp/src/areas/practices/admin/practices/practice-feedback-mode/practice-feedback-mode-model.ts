import type {
	FeedbackModeAssignment,
	Practice,
	PracticeGroup,
	PracticeReviewSettings,
} from "@/api/types.gen";
import { currentDefinition } from "@/areas/practices/admin/practices/practice-definition-fields";
import type { CountedFeedbackMode, FeedbackModeLevel } from "@/lib/practice-feedback-mode";

export const UNASSIGNED_GROUP_KEY = "__unassigned__";

export interface FeedbackModeGroup {
	key: string;
	/** Null for the practices that sit in no group; that bucket holds no feedback mode of its own. */
	group: PracticeGroup | null;
	name: string;
	counts: Record<CountedFeedbackMode, number>;
	overriddenCount: number;
	practices: Practice[];
	totalPractices: number;
}

/** Whether Hephaestus reviews the practice. Reviewed by people or nobody is independent of feedback mode. */
export function reviewedByHephaestus(practice: Pick<Practice, "slug" | "currentVersion">): boolean {
	return currentDefinition(practice).reviewedBy.by === "HEPHAESTUS";
}

/** Chosen at this level rather than inherited from the level above. */
export function isOverridden(
	assignment: FeedbackModeAssignment,
	level: FeedbackModeLevel,
): boolean {
	return assignment.source === level;
}

export function practiceName(practice: Pick<Practice, "slug" | "currentVersion">): string {
	return currentDefinition(practice).name;
}

export interface GroupOptions {
	overridesOnly?: boolean;
}

export function groupPracticesByGroup(
	groups: readonly PracticeGroup[],
	practices: readonly Practice[],
	{ overridesOnly = false }: GroupOptions = {},
): FeedbackModeGroup[] {
	const byGroup = new Map<string, Practice[]>();
	for (const practice of [...practices].sort((a, b) => a.position - b.position)) {
		const key = practice.groupSlug ?? UNASSIGNED_GROUP_KEY;
		const bucket = byGroup.get(key);
		if (bucket) {
			bucket.push(practice);
		} else {
			byGroup.set(key, [practice]);
		}
	}

	const result: FeedbackModeGroup[] = [...groups]
		.sort((a, b) => a.position - b.position)
		.map((group) => bucketOf(group.slug, group, group.name, byGroup.get(group.slug) ?? []));
	const unassigned = byGroup.get(UNASSIGNED_GROUP_KEY);
	if (unassigned) {
		result.push(bucketOf(UNASSIGNED_GROUP_KEY, null, "Unassigned", unassigned));
	}

	if (!overridesOnly) {
		return result;
	}
	return result
		.map((bucket) => ({
			...bucket,
			practices: bucket.practices.filter((practice) =>
				isOverridden(practice.feedbackMode, "PRACTICE"),
			),
		}))
		.filter(
			(bucket) =>
				bucket.practices.length > 0 ||
				(bucket.group !== null && isOverridden(bucket.group.feedbackMode, "GROUP")),
		);
}

function bucketOf(
	key: string,
	group: PracticeGroup | null,
	name: string,
	practices: Practice[],
): FeedbackModeGroup {
	return {
		key,
		group,
		name,
		counts: countByFeedbackMode(practices),
		overriddenCount: practices.filter((practice) => isOverridden(practice.feedbackMode, "PRACTICE"))
			.length,
		practices,
		totalPractices: practices.length,
	};
}

function countByFeedbackMode(practices: readonly Practice[]): Record<CountedFeedbackMode, number> {
	const counts: Record<CountedFeedbackMode, number> = {
		OFF: 0,
		ON_REQUEST: 0,
		AUTOMATIC: 0,
	};
	for (const practice of practices) {
		const { effective } = practice.feedbackMode;
		// Approve first ended: a stored practice in it counts as Automatic, as the server counts it.
		counts[effective === "APPROVE_FIRST" ? "AUTOMATIC" : effective] += 1;
	}
	return counts;
}

export function countOverrides(
	groups: readonly PracticeGroup[],
	practices: readonly Practice[],
): { practices: number; groups: number } {
	return {
		practices: practices.filter((practice) => isOverridden(practice.feedbackMode, "PRACTICE"))
			.length,
		groups: groups.filter((group) => isOverridden(group.feedbackMode, "GROUP")).length,
	};
}

/** What keeps a copy off the work at one level, or null when nothing at or above that level does. */
export type WorkCopyLock = "workspace" | "group" | "off";

/**
 * Whether one level allows a copy on the work. A level with no mode of its own follows the level
 * above, and only a level that set its mode can narrow. This mirrors the server, so an override
 * can turn a copy off and can never turn on what the workspace turned off.
 */
function levelAllows(assignment: FeedbackModeAssignment): boolean {
	return assignment.override === null || assignment.workCopyEnabled;
}

export interface WorkCopyState {
	/** Whether every level down to this one allows a copy on the work. */
	allowed: boolean;
	/** Why the switch cannot change here, or null. Feedback that is off locks it, and so does a level above. */
	lock: WorkCopyLock | null;
}

export function workspaceWorkCopy(
	settings: Pick<PracticeReviewSettings, "workCopyEnabled" | "defaultFeedbackMode">,
): WorkCopyState {
	return {
		allowed: settings.workCopyEnabled,
		lock: settings.defaultFeedbackMode === "OFF" ? "off" : null,
	};
}

export function groupWorkCopy(group: PracticeGroup, workspace: WorkCopyState): WorkCopyState {
	const allowed = workspace.allowed && levelAllows(group.feedbackMode);
	if (!workspace.allowed) {
		return { allowed, lock: "workspace" };
	}
	return { allowed, lock: group.feedbackMode.effective === "OFF" ? "off" : null };
}

/** `group` is the group that holds the practice, or null when it holds none. */
export function practiceWorkCopy(
	practice: Practice,
	workspace: WorkCopyState,
	group: WorkCopyState | null,
): WorkCopyState {
	const allowed = (group ?? workspace).allowed && levelAllows(practice.feedbackMode);
	if (!workspace.allowed) {
		return { allowed, lock: "workspace" };
	}
	if (group !== null && !group.allowed) {
		return { allowed, lock: "group" };
	}
	return { allowed, lock: practice.feedbackMode.effective === "OFF" ? "off" : null };
}

export const WORK_COPY_LOCK_REASONS: Record<WorkCopyLock, string> = {
	workspace: "Off for the workspace. Turn it on there first.",
	group: "Off for its group. Turn it on there first.",
	off: "Feedback is off here, so nothing posts on the work.",
};

// The answers of `/work/counts`, `/work/durations` and `/work/items`, declared by hand. These
// types go away when the generated client has them.
import type { VisibleReference } from "@/api/types.gen";

export interface WorkCount {
	count: number;
	query: string;
	before?: { count: number; query: string };
}

export interface WorkCountGroup {
	by: Partial<Record<string, string>>;
	count: WorkCount;
	oldest?: Date;
	latest?: Date;
	people?: number;
}

export interface WorkCounts {
	asOf: Date;
	from?: string;
	to?: string;
	total: WorkCount;
	groups: WorkCountGroup[];
}

export interface WorkDurationGroup {
	by: Partial<Record<string, string>>;
	median?: number;
	quartiles?: { lower: number; upper: number };
	n: WorkCount;
}

export interface WorkDurations {
	asOf: Date;
	measure: string;
	groups: WorkDurationGroup[];
}

export interface WorkLabel {
	name: string;
	color?: string;
}

export interface PersonRef {
	key: string;
	name: string;
	avatarUrl?: string;
	account: VisibleReference;
}

export interface WorkPerson {
	person: PersonRef;
	role: "author" | "assignee" | "reviewer";
}

export interface WorkReadItem {
	id: string;
	kind: string;
	tool: string;
	reference: VisibleReference;
	place?: string;
	state?: string;
	draft?: boolean;
	labels: WorkLabel[];
	commentCount?: number;
	sourceBranch?: string;
	targetBranch?: string;
	milestone?: string;
	people: WorkPerson[];
	openedAt?: Date;
	closedAt?: Date;
	mergedAt?: Date;
	lastEventAt?: Date;
	reviewRequestedAt?: Date;
}

export interface WorkItemPage {
	content: WorkReadItem[];
	nextCursor?: string;
	total?: WorkCount;
	asOf: Date;
}

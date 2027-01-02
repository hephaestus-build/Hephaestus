import type { WorkReason } from "@/domain/integrations/contract/define-integration";
import type { WorkListItem } from "@/domain/integrations/contract/work-list-item";

export type WorkItem = WorkListItem & { reason?: WorkReason };

export type { WorkPerson, PersonRef } from "@/domain/integrations/contract/work-list-item";

export interface WorkQuery {
	place?: string;
	person?: string;
	role?: "author" | "reviewer" | "assignee" | "reviewed";
	from?: string;
	to?: string;
	tool?: string;
	kind?: string;
	state?: string;
	stage?: "opened" | "review" | "merged";
	lane?: "open" | "draft" | "changes" | "failed" | "review" | "merge" | "none";
	waits?: "review" | "author" | "checks";
	waitsFor?: string;
	olderThan?: string;
	url?: string;
	measure?: "first-review" | "merge";
}

export interface WorkItemsQuery extends WorkQuery {
	cursor?: string;
	sort?: "-lastEventAt" | "openedAt";
	size?: number;
}

export type WorkGroupKey =
	| "person"
	| "place"
	| "tool"
	| "kind"
	| "state"
	| "stage"
	| "lane"
	| "day"
	| "week";
export interface WorkCountsQuery extends WorkQuery {
	by: WorkGroupKey[];
}
export interface WorkDurationsQuery extends Omit<WorkQuery, "person" | "role" | "waitsFor"> {
	measure: "first-review" | "merge";
	by?: ("place" | "tool" | "kind")[];
}

export interface WorkCount {
	count: number;
	query: string;
	before?: { count: number; query: string };
}
export interface WorkItemPage {
	content: WorkItem[];
	nextCursor?: string;
}
export interface WorkCountGroup {
	by: Partial<Record<WorkGroupKey, string>>;
	count: WorkCount;
	oldest?: Date;
	latest?: Date;
}
export interface WorkCounts {
	asOf: Date;
	from?: string;
	to?: string;
	total: WorkCount;
	groups: WorkCountGroup[];
}
export interface WorkDurationGroup {
	by: Partial<Record<"place" | "tool" | "kind", string>>;
	median?: number;
	quartiles?: { lower: number; upper: number };
	n: WorkCount;
}
export interface WorkDurations {
	asOf: Date;
	measure: "first-review" | "merge";
	groups: WorkDurationGroup[];
}

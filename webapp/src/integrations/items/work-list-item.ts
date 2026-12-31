import type { VisibleReference } from "@/api/types.gen";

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

export interface WorkLabel {
	name: string;
	color?: string;
}

export interface WorkListItem {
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
	/** The teams of the reader whose review the work asks for. */
	requestedTeams?: readonly string[];
}

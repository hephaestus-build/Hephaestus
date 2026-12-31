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

export interface WorkListItem {
	id: string;
	kind: string;
	tool: string;
	reference: VisibleReference;
	place?: string;
	draft?: boolean;
	people: WorkPerson[];
	openedAt?: Date;
	lastEventAt?: Date;
	reviewRequestedAt?: Date;
	/** The teams of the reader whose review the work asks for. */
	requestedTeams?: readonly string[];
}

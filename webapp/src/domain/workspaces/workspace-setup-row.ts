import type { ReactNode } from "react";

import type { WorkspaceSetupStatus } from "./workspace-setup-status-defs";

export type WorkspaceSetupRowId =
	| "sources"
	| "practiceReviews"
	| "practices"
	| "reviewModel"
	| "feedbackMode"
	| "firstReview";

export interface WorkspaceSetupRow {
	id: WorkspaceSetupRowId;
	/** Tells the rows of two tools apart. */
	source?: string;
	title: ReactNode;
	status: WorkspaceSetupStatus;
	/** The fact in a sentence or two, such as "Syncing · 40%. Work appears after the first sync." */
	summary: string;
}

export const UNKNOWN_SETUP_SUMMARY = "We could not check the status.";

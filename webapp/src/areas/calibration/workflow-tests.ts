import type { ReactNode } from "react";

import type { Outcome } from "@/components/practice-vocabulary/outcome-defs";

import type { TestReading } from "./test-reading-defs";

/** The kind of the drawer level that a row opens. It is here, not beside the table, because a route's search schema reads it. */
export const TEST_LEVEL_KIND = "test";

/** One test of one workflow version on one test case. */
export interface TestSide {
	running: boolean;
	outcome?: Outcome;
	summary?: string;
	/** True when the run stopped early or a step failed. Its outcome is then not compared. */
	incomplete: boolean;
	/** The way to the run, such as a link to its page. */
	open?: ReactNode;
}

/** What one practice found for one target of a test case, against the expected answer. */
export interface WorkflowTestRow {
	id: string;
	/** The drawer level of the test case and practice, as `DetailStackEntry.id`. */
	level: string;
	testCase: string;
	practice: string;
	/** The person the result is about, absent when it is about the work. */
	about?: string;
	expected?: Outcome;
	inUse?: TestSide;
	tested?: TestSide;
	reading: TestReading;
}

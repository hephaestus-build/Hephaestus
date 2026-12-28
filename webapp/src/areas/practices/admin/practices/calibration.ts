import type { ReactNode } from "react";
import type { ComparisonTest, SavedCase, ResultOutcome } from "@/api/types.gen";

export type Versions<T> = [T] | [T, T];

export interface TestPlan {
	saved: SavedCase;
	versions: { title: string; name: string; scope: string; model: string }[];
	estimatedCost?: number;
	limitations: string[];
}

export interface VersionTest extends Pick<
	ComparisonTest,
	"reviewId" | "state" | "reason" | "model" | "elapsedSeconds" | "cost" | "outcome" | "questions"
> {
	title: string;
	name: string;
	steps?: ReactNode;
	repeatedOutcomes?: ResultOutcome[];
	onCancel?: () => void;
	cancelling?: boolean;
}

export interface Comparison {
	saved: SavedCase;
	tests: VersionTest[];
	workTitle?: string;
	expected?: ResultOutcome;
	verdict?: "better" | "worse" | "same";
	onExpect?: (outcome: ResultOutcome | undefined) => void;
}

export function caseLimitation(code: string) {
	switch (code) {
		case "LINKED_WORK_NOT_PROVEN_COMPLETE": {
			return "Some linked work may be missing.";
		}
		case "WORDS_LEFT_OUT": {
			return "The saved work leaves out some text.";
		}
		default: {
			return "The saved work has a limitation this version cannot describe.";
		}
	}
}

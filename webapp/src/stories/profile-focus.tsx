import type { OwnQuestion } from "@/domain/learning/question-status";
import type { LoadState } from "@/lib/panel-state";
import { everyChoice, FocusExample } from "@/modules/plans/goals/focus-examples";

type Questions = ReadonlyMap<string, readonly OwnQuestion[]> | undefined;

/** The In focus section as the route of the Profile composes it. */
export const inFocusSection = (questions: Questions) => <FocusExample questions={questions} />;

/** The section while its read loads, or after it failed. */
export function focusSectionIn(state: LoadState) {
	return function section(questions: Questions) {
		return <FocusExample state={state} questions={questions} />;
	};
}

/** Nothing is in focus, so every outcome is a choice. */
export const nothingInFocusSection = (questions: Questions) => (
	<FocusExample items={[]} choices={everyChoice} questions={questions} />
);

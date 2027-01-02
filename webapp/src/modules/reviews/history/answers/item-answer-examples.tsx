import type { WorkCheck, WorkEvidence } from "@/api/types.gen";
import type { ItemReviewData } from "@/domain/items/ItemReview";

import { answerSlots, itemAnswer } from "./item-answers";
import { ItemAnswerEvidence } from "./ItemAnswerEvidence";

export type ExampleCheck = WorkCheck & { evidence?: WorkEvidence[] };

export function exampleAnswers(
	checks: readonly ExampleCheck[],
	recordedAt: Date,
): Pick<ItemReviewData, "counts" | "checks"> {
	const counts: Record<string, number> = {};
	for (const { interpretation, status } of checks) {
		const counted = interpretation ?? status;
		counts[counted] = (counts[counted] ?? 0) + 1;
	}
	return {
		counts: answerSlots(counts),
		checks: checks.map(({ evidence, ...check }) => ({
			...itemAnswer(check),
			evidence: evidence && (
				<ItemAnswerEvidence
					findings={[]}
					check={{
						id: check.checkId,
						status: check.status,
						explanation: check.explanation,
						recordedAt,
						evidence,
						fromPerson: false,
						people: [],
						disputes: [],
					}}
				/>
			),
		})),
	};
}

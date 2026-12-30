import type { ProblemBaselineState } from "@/api/types.gen";
import { ItemReference, ItemScope } from "./ItemReference";
import { relationLabel, type Relation } from "./relations";
import { WorkPart } from "./WorkPart";

const outcomes = {
	ABSENT: "No longer present",
	UNCHANGED: "Unchanged",
	UPDATED: "Updated",
	NEW: "New",
} satisfies Record<ProblemBaselineState, string>;

export function outcomeLabel(outcome: ProblemBaselineState) {
	return outcomes[outcome];
}

/** One link between two records. The sentence, list and timeline use the same direction. */
export function WorkRelation({ relation }: { relation: Relation }) {
	return (
		<ItemScope
			items={[relation.from, relation.type === "feedback" ? relation.to.work : relation.to]}
		>
			<span className="wrap-anywhere">
				<ItemReference to={relation.from} /> {relationLabel(relation)}{" "}
				{relation.type === "feedback" ? (
					<>
						<ItemReference to={relation.to.work} /> · <WorkPart part={relation.to} /> ·{" "}
						<strong className="font-medium">{outcomeLabel(relation.outcome)}</strong>
					</>
				) : (
					<ItemReference to={relation.to} />
				)}
			</span>
		</ItemScope>
	);
}

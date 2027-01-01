import type { ItemParts } from "@/domain/integrations/contract/define-integration";

import type { EvidencePiece } from "@/api/types.gen";
import { EvidenceExcerpt } from "@/domain/evidence/EvidenceFrame";
import { ItemReview } from "@/domain/items/ItemReview";
import { minutesBefore } from "@/stories/story-clock";

export const itemPageParts = {
	partLink: (anchor: string) => <a href={`#${encodeURI(anchor).replaceAll("#", "%23")}`} />,
} satisfies Pick<ItemParts, "partLink">;

export function itemPageReview(
	{ reference, level }: Pick<ItemParts, "reference" | "level">,
	practiceName: string,
	explanation: string,
	piece?: EvidencePiece,
) {
	return (
		<ItemReview
			reference={reference}
			level={level}
			checkLink={(id) => <a href={`#check-${id}`} />}
			review={{
				recordedAt: minutesBefore(18),
				link: <a href="#review" />,
				counts: { NOT_MET: 1, MET: 1 },
				checks: [
					{ checkId: "10", practiceName: "Describe the change", outcome: "MET" },
					{
						checkId: "11",
						practiceName,
						outcome: "NOT_MET",
						explanation,
						evidence: piece && (
							<EvidenceExcerpt state={{ status: "ready", piece }}>
								<p>{explanation}</p>
							</EvidenceExcerpt>
						),
					},
				],
			}}
		/>
	);
}

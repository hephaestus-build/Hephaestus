import type { ItemParts } from "@/integrations/define-integration";

import type { EvidencePiece } from "@/api/types.gen";
import { EvidenceExcerpt } from "@/integrations/citations/EvidenceFrame";
import { ItemReview } from "@/integrations/items/ItemReview";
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
			resultLink={(id) => <a href={`#result-${id}`} />}
			review={{
				recordedAt: minutesBefore(18),
				link: <a href="#review" />,
				counts: { NOT_MET: 1, MET: 1 },
				results: [
					{ resultId: "10", practiceName: "Describe the change", outcome: "MET" },
					{
						resultId: "11",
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

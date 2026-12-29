import { fn } from "storybook/test";
import { PracticeGuidance } from "@/areas/practices/practice-guidance/PracticeGuidance";
import { listedResultOf } from "@/areas/reviews/practice-profile/observation-filter";
import { PracticeWorkReviewHistory } from "@/areas/reviews/practice-profile/PracticeWorkReviewHistory";
import { ReviewResultDetails } from "@/areas/reviews/profile/ReviewResultRow";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { detailResult } from "@/stories/practice-detail-story-mock-data";
import { bundledGuidance, bundledPractice } from "@/stories/practice-guidance-story-mock-data";

export const guideTitle = detailResult.practiceName;
export const guide = (
	<PracticeGuidance
		headingLevel={2}
		words={bundledPractice}
		guidance={{ status: "ready", ...bundledGuidance }}
		afterIntro={
			<>
				<Section
					title="Your latest work"
					description={detailResult.item.title ?? detailResult.item.label}
				>
					<ReviewResultDetails result={detailResult} />
				</Section>
				<PracticeWorkReviewHistory
					state={{ status: "ready", results: [listedResultOf(detailResult)] }}
					feedback={[]}
					onSelect={fn()}
					more={
						<Button variant="outline" onClick={fn()}>
							See your full history
						</Button>
					}
				/>
			</>
		}
	/>
);

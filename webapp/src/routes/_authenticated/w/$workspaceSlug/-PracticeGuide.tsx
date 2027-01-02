import { hasText } from "@/lib/text";
import { EntryPageMarkdown } from "@/modules/learning/entry/EntryPageMarkdown";
import { useLearningEntry } from "@/modules/learning/entry/use-learning-entry";
import {
	PracticeGuide,
	type PracticeGuideProps,
} from "@/modules/mentoring/conversations/feedback/PracticeGuide";

/** The guide of a practice, which is its entry in Learning. */
export function LearningPracticeGuide({
	workspaceSlug,
	practiceSlug,
	note,
}: {
	workspaceSlug: string;
	practiceSlug: string;
	note?: PracticeGuideProps["note"];
}) {
	const read = useLearningEntry(workspaceSlug, practiceSlug, "RESOURCE");
	if (read.status !== "ready" || read.entry?.type !== "PRACTICE") {
		return <PracticeGuide state={read.status === "ready" ? { status: "ready" } : read} />;
	}
	const { summary, page, pictures } = read.entry;
	return (
		<PracticeGuide
			state={{
				status: "ready",
				entry: {
					summary,
					page: hasText(page) && (
						<EntryPageMarkdown page={page} pictures={pictures} headingLevel={3} />
					),
				},
			}}
			note={note}
		/>
	);
}

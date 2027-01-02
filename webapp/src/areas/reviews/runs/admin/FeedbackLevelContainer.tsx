import { useFeedbackController } from "@/areas/reviews/hooks/use-feedback-controller";
import { FeedbackLevel, type FeedbackLevelProps } from "./FeedbackLevel";

/** The sheet of one piece of feedback, read by its own id. */
export function FeedbackLevelContainer({
	workspaceSlug,
	feedbackId,
	...level
}: Pick<FeedbackLevelProps, "nested" | "path"> & { workspaceSlug: string; feedbackId: string }) {
	return <FeedbackLevel {...level} {...useFeedbackController(workspaceSlug, feedbackId)} />;
}

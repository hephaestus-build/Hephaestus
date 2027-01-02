import { loadFeedbackMarkdown } from "@/areas/reviews/runs/admin/FeedbackBody";

/** Only stories that can show feedback need its Markdown renderer before the first render. */
export async function feedbackMarkdownLoader() {
	await loadFeedbackMarkdown();
}

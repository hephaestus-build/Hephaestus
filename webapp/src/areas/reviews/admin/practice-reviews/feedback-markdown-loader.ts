import { loadFeedbackMarkdown } from "./FeedbackBody";

/** Only stories that can show feedback need its Markdown renderer before the first render. */
export async function feedbackMarkdownLoader() {
	await loadFeedbackMarkdown();
}

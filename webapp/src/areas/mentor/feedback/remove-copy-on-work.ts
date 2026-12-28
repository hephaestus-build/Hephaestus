import { answerOwnFeedback, readOwnFeedbackCard, removeOwnFeedbackComment } from "@/api/sdk.gen";

export async function disagreeAndRemoveCopy(path: { workspaceSlug: string; feedbackId: string }) {
	const { data } = await readOwnFeedbackCard({ path, throwOnError: true });
	// An existing disagreement can still have a private note. A removal retry keeps it.
	if (data.kind !== "COPY_ONLY" && data.response?.resolution !== "DISAGREE") {
		await answerOwnFeedback({ path, body: { resolution: "DISAGREE" }, throwOnError: true });
	}
	await removeOwnFeedbackComment({ path, throwOnError: true });
}

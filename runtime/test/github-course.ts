import { startCourseRuntime } from "./course-runtime.ts";

export async function startGitHubRuntime() {
	return startCourseRuntime({
		title: "limits.ts",
		passage: "const limit = input || 10;",
		place: "limits.ts#L1",
		explanation: "The default limit is ten to protect the queue.",
		comment: "Explain why the default limit is ten.",
		objection: "The pull request description already explains the limit of ten.",
		correction: "The description explains the default limit of ten. I missed that.",
		discussion: "discussion",
	});
}

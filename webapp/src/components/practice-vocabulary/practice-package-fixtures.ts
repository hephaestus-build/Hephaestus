import type { PracticeReleaseProposal } from "@/api/types.gen";

export const removedPackage = {
	before: { key: "hand-off", version: 2, practiceKey: "names-issue" },
	after: null,
	added: [],
	changed: [],
	removed: ["prompts/check.md", "workflow.json", "workflow.ts"],
} satisfies NonNullable<PracticeReleaseProposal["packageChanges"]>;

import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { branch } from "@/integrations/figma/foundations/fixtures";
import { BranchReview } from "./Design";

const meta = preview.meta({
	component: BranchReview,
	parameters: { layout: "padded" },
	decorators: [caption("BranchReview")],
	args: { branch: { ...branch, state: "ACTIVE" } },
});
export const Default = meta.story({});
export const InReview = meta.story({ args: { branch: { ...branch, state: "IN_REVIEW" } } });
export const ChangesSuggested = meta.story({
	args: { branch: { ...branch, state: "CHANGES_SUGGESTED" } },
});
export const Approved = meta.story({ args: { branch: { ...branch, state: "APPROVED" } } });
export const Conflicts = meta.story({ args: { branch: { ...branch, state: "CONFLICTS" } } });
export const Merged = meta.story({ args: { branch: { ...branch, state: "MERGED" } } });
export const Archived = meta.story({ args: { branch: { ...branch, state: "ARCHIVED" } } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });

import { expect, it } from "vitest";
import { adapter } from "@/integrations/gitlab/artwork";
import { Job, Pipeline, Branch } from "@/integrations/gitlab/foundations/glyphs";
import { ci } from "@/integrations/gitlab/items/pull-request/pipeline-state";

it("uses GitLab branch, pipeline and job glyphs and states", () => {
	expect(adapter.kind("branch")).toBe(Branch);
	expect(adapter.kind("scm.pipeline")).toBe(Pipeline);
	expect(adapter.kind("check")).toBe(Job);
	expect(adapter.state("scm.pipeline", "RUNNING")).toBe(ci.running);
	expect(adapter.state("check", "running")).toBe(ci.running);
	expect(adapter.state("scm.check", "not_yet_known")).toBeUndefined();
});
it("keeps the task glyph when open and distinguishes a resolved discussion", () => {
	expect(adapter.state("scm.task", "OPEN")?.icon).toBe(adapter.kind("scm.task"));
	expect(adapter.state("scm.task", "MERGED")).toBeUndefined();
	expect(adapter.state("scm.discussion", "RESOLVED")?.label).toBe("Resolved");
});

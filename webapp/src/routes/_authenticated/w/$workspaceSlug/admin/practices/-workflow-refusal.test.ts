import { expect, it, vi } from "vitest";
import { workflowRefusal } from "./-workflow-refusal";

it("keeps folder locations and validation errors without exposing other request fields", () => {
	const problem = {
		status: 400,
		detail: "Check the folder.",
		files: { "practice.md": "private" },
		errors: { reason: ["Too long."] },
		problems: [{ path: "workflow/main.ts", line: 7, column: 1, message: "Unknown step." }],
	};
	expect(workflowRefusal(problem, vi.fn())).toStrictEqual({
		detail: "Check the folder.\nreason: Too long.\nworkflow/main.ts:7:1: Unknown step.",
	});
});

it.each([409, 412])("requires a fresh preview on %i and never writes over a conflict", (status) => {
	const refresh = vi.fn();
	const refused = workflowRefusal(
		{
			status,
			detail: "The version changed.",
			conflicts: [
				{
					practiceSlug: "review",
					by: { displayName: "Sam" },
					changed: [{ field: "Name", before: "First", after: "Second" }],
				},
			],
		},
		refresh,
	);
	expect(refused?.stale?.difference).toBe("review · Saved by Sam · Name: First → Second");
	expect(refresh).not.toHaveBeenCalled();
	refused?.stale?.onRefresh();
	expect(refresh).toHaveBeenCalledOnce();
});

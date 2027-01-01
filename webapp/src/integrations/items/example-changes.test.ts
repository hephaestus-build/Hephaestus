import { expect, it } from "vitest";
import { exampleReference } from "@/stories/integrations/test-data";
import { exampleChanges } from "./example-changes";

it("uses the first site with a matching example while the workspace options load", () => {
	const example = exampleChanges(
		[],
		[
			exampleReference({ id: "channel", kind: "chat.channel", provider: "SLACK" }),
			exampleReference({ id: "project", kind: "gitlab.project", provider: "GITLAB" }),
		],
	);
	expect(example.work.reference.nativeLabel).toBe("!34");
	expect(example.place.noun.one).toBe("project");
	expect(example.noun.one).toBe("merge request");
});

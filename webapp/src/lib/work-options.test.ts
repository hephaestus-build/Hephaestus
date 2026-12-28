import type { WorkOption } from "@/api/types.gen";
import { describe, expect, it } from "vitest";
import { itemKindLabel, itemKindNoun, workKindFilter, workKindChoices } from "./item-kinds";
import { toScmProviderType, getProviderTerms } from "./provider/provider-terms";

const options = [{
    kind: "tracker.ticket", provider: "GITLAB", name: {one: "ticket", many: "tickets"},
    part: {one: "entry", many: "entries"}, events: [], roles: [], onWork: [],
}] satisfies WorkOption[];

describe("work options", () => {
    it("uses the provider's words without guessing another provider", () => {
        expect(itemKindLabel("tracker.ticket", 2, "GITLAB", options)).toBe("Tickets");
        expect(itemKindNoun("tracker.ticket", 1, "GITHUB", options)).toBe("piece of work");
    });
    it("keeps an obsolete filter until it is cleared", () => {
        expect(workKindFilter.parse("old.chapter")).toBe("old.chapter");
        expect(workKindChoices(options, "old.chapter")).toEqual(["tracker.ticket", "old.chapter"]);
        expect(workKindChoices(options, undefined)).toEqual(["tracker.ticket"]);
        for (const invalid of [null, 123, "a.", "a.b.c", "a." + "b".repeat(63)]) {
            expect(workKindFilter.parse(invalid)).toBeUndefined();
        }
    });
    it("does not present an unknown source as GitHub", () => {
        expect(getProviderTerms(toScmProviderType("OTHER")).pullRequest).toBe("Pull or merge request");
    });
});

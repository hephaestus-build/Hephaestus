import { render } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { article, count } from "@/lib/work-nouns";

import { notes } from "@/stories/integrations/examples";
import { ItemReference, ItemScope } from "./ItemReference";
import {
	activity,
	group,
	mention,
	sentence,
	waitingFor,
	writeSentence,
	type SentencePart,
} from "./phrasing";
import { Sentence } from "./sentence";
import {
	articleRef,
	pendingCheck,
	openPull,
	facts,
	merge,
	mirror,
	people,
	pull,
	related,
	sam,
	unavailable,
} from "./token-examples";

describe("the same sentence in text and on screen", () => {
	it.each<[readonly SentencePart[], string]>([
		[activity(sam, { code: "APPROVED", name: "approved" }, merge), "Sam approved !18 in atlas/web"],
		[
			activity(sam, { code: "ACCEPTED", name: "accepted" }, { ...merge, place: unavailable }),
			"Sam accepted !18",
		],
		[
			activity(sam, { code: "PUBLISHED", name: "published" }, articleRef),
			"Sam published “Whose names appear on a map?”",
		],
		[
			sentence("Read", pull, ", then reopen", { ...pull }, "."),
			"Read Save the last stop #18, then reopen web#18.",
		],
		[sentence("Read ", mention(pull, "number"), " (", pull, ")."), "Read #18 (web#18)."],
		[
			sentence("See", mention(merge, "placed"), "."),
			"See Keep the route after a reload !18 · atlas/web · GitLab · code.example.org.",
		],
		[waitingFor([pendingCheck], openPull), "Waiting for 1 check on #18"],
		[
			waitingFor([pendingCheck, { ...pendingCheck, id: "sync" }], openPull),
			"Waiting for 2 checks on #18",
		],
		[waitingFor([], pull), ""],
		[waitingFor([pendingCheck], unavailable), "Work unavailable"],
		[activity(sam, { code: "APPROVED", name: "approved" }, unavailable), "Work unavailable"],
		[
			sentence(mention(merge, "number"), "and", group([mirror], { level: "number" })),
			"atlas/web!18 · code.example.org and atlas/web!18 · research.example.org",
		],
		[sentence(group(related, { level: "number", limit: 2 })), "web#18, #21 and 2 more"],
		[sentence(group([pull, merge], { level: "number", limit: 9 })), "#18 and !18"],
		[sentence(group([merge], { limit: 0 })), "1 more"],
		[sentence(group([])), ""],
		[
			sentence(group([pull, merge, articleRef], { variant: "count" })),
			"1 pull request on GitHub, 1 merge request on GitLab and 1 document on Quillroom",
		],
		[
			sentence(group([merge, mirror], { variant: "count" })),
			"1 merge request on code.example.org and 1 merge request on research.example.org",
		],
		[
			sentence(
				group([notes, articleRef, { ...articleRef, id: "page-376" }, unavailable], {
					variant: "count",
				}),
			),
			"1 document on Outline, 2 documents on Quillroom and Work unavailable",
		],
		[sentence(group(people, { variant: "count" })), "5 people"],
		[sentence(group([unavailable, unavailable], { variant: "count" })), "Work unavailable"],
		[
			sentence(group(people, { variant: "stack", limit: 2 })),
			"Ari Rowan @ari-r, Ari Rowan @arowan, Jo Kim @jo, Kit Li @kit and Sam",
		],
		[
			sentence("Read “", articleRef, "”", "before", merge, "."),
			"Read “Whose names appear on a map?” before web!18.",
		],
		[sentence("Work", "!18"), "Work !18"],
		[sentence("Reopen", merge, "?"), "Reopen web!18?"],
	])("writes and renders %s as %s", (parts, expected) => {
		const { container } = render(<Sentence parts={parts} interactive={false} />, {
			reactStrictMode: true,
		});
		const text = document.createElement("div");
		text.append(container.cloneNode(true));
		for (const decoration of text.querySelectorAll('[aria-hidden="true"]')) {
			decoration.remove();
		}
		expect(text.textContent).toBe(expected);
		expect(writeSentence(parts)).toBe(expected);
	});

	it("preserves irregular plurals, mass nouns, initials and exceptions to the vowel rule", () => {
		expect(count(1200, sam.noun)).toBe("1,200 people");
		expect(count(0, { one: "work", many: "work" })).toBe("0 pieces of work");
		expect(article({ one: "issue", many: "issues" })).toBe("an issue");
		expect(article({ one: "user", many: "users" })).toBe("a user");
		expect(article({ one: "MR", many: "MRs" })).toBe("an MR");
		expect(article({ one: "URL", many: "URLs" }, "a")).toBe("a URL");
		expect(article(pull.noun)).toBe("a pull request");
	});
});

describe("updates to a view", () => {
	it("discards the last title, link, evidence and facts when access changes", () => {
		const { container, rerender, queryByRole } = render(
			<ItemReference to={pull} level="rich" facts={facts} />,
		);
		expect(queryByRole("link")?.getAttribute("href")).toBe(pull.url);
		expect(container.textContent).toContain("Phone layout");
		rerender(<ItemReference to={{ ...pull, ...unavailable }} level="preview" facts={facts} />);
		expect(container.textContent).toBe("Work unavailable");
		expect(queryByRole("link")).toBeNull();
		expect(queryByRole("button")).toBeNull();
		expect(container.innerHTML).not.toContain("atlas");
		rerender(<ItemReference to={merge} level="short" />);
		expect(queryByRole("link")?.getAttribute("href")).toBe(merge.url);
	});

	it("keeps a denied place and a cached path out of a native preview", () => {
		const hidden = { ...merge.place, ...unavailable };
		const { container } = render(
			<ItemReference
				to={{ ...merge, place: hidden, path: "stale/path", url: undefined }}
				level="preview"
				interactive={false}
			/>,
		);
		expect(container.textContent).toContain(merge.title);
		expect(container.textContent).not.toContain("stale/path");
		expect(container.textContent).not.toContain(merge.place.nativeLabel);
	});

	it("unlinks indistinguishable histories but restores a unique number after a row leaves", () => {
		const twin = { ...pull, origin: { ...pull.origin, sourceKey: "other" } };
		const { container, queryByRole, rerender } = render(
			<ItemScope items={[pull, twin]}>
				<ItemReference to={pull} level="number" />
			</ItemScope>,
		);
		expect(container.textContent).toContain("1 of 2");
		expect(queryByRole("link")).toBeNull();
		rerender(
			<ItemScope items={[pull]}>
				<ItemReference to={pull} level="number" />
			</ItemScope>,
		);
		expect(queryByRole("link")?.getAttribute("href")).toBe(pull.url);
		expect(container.textContent).not.toContain("1 of 2");
	});
});

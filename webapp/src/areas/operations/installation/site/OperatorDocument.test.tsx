import { assert, describe, expect, it } from "vitest";

import { render, screen } from "@testing-library/react";
import {
	isSafeLegalHref,
	isSafeLegalImageSrc,
} from "@/areas/operations/installation/site/lib/legal";

import { documentOutline } from "./lib/document-outline";
import { OperatorDocument, OperatorNotice } from "./OperatorDocument";

declare global {
	interface Window {
		/** Set by the `<script>` in the hostile fixture, if the sanitiser ever lets one run. */
		__xss_executed__?: true;
		/** Set from inside the fixture's `<iframe srcdoc>`, if the frame ever renders. */
		__xss_frame__?: 1;
		/** Set by the fixture image's `onerror`, if an event handler ever survives. */
		__xss_onerror__?: 1;
	}
}

// Operator-supplied Markdown is untrusted. These fixtures inject every
// attack primitive we promised to strip: raw HTML, javascript: hrefs,
// data: images, and event handlers. If any reach the DOM, the guard has
// regressed.
const HOSTILE_MARKDOWN = `# Hostile

<script>window.__xss_executed__ = true;</script>

<iframe srcdoc="<script>parent.__xss_frame__=1</script>"></iframe>

<img src="x" onerror="window.__xss_onerror__=1">

[click me](javascript:alert(1))

[autolink](<javascript:alert(3)>)

[ref-style][ref]

[ref]: javascript:alert(2)

[spoof title](https://tum.de "evil-tooltip")

[ok link](https://tum.de)

![bad](data:image/png;base64,AAA)

![ok](https://tum.de/logo.png "spoof-img-title")
`;

describe("OperatorDocument", () => {
	it("strips raw HTML, javascript: hrefs, and data: images from operator markdown", () => {
		const { container } = render(<OperatorDocument>{HOSTILE_MARKDOWN}</OperatorDocument>);

		expect(container.querySelector("script")).toBeNull();
		expect(container.querySelector("iframe")).toBeNull();

		for (const el of container.querySelectorAll("*")) {
			for (const attr of el.getAttributeNames()) {
				expect(attr.toLowerCase().startsWith("on")).toBe(false);
			}
		}

		const anchors = [...container.querySelectorAll("a")];
		expect(anchors.length).toBeGreaterThan(0);
		// The raw attribute, with no `?? ""` stand-in: a link with no href at all has to fail too.
		for (const anchor of anchors) {
			const href = anchor.getAttribute("href");
			expect({ href, safe: isSafeLegalHref(href) }).toStrictEqual({ href, safe: true });
		}

		const images = [...container.querySelectorAll("img")];
		for (const image of images) {
			const src = image.getAttribute("src");
			expect({ src, safe: isSafeLegalImageSrc(src) }).toStrictEqual({ src, safe: true });
		}

		// Markdown titles (`[x](u "title")`, `![x](u "title")`) are a UI-spoof
		// primitive from an untrusted author. SafeAnchor/SafeImage drop them.
		for (const el of container.querySelectorAll("a, img")) {
			expect(el.hasAttribute("title")).toBe(false);
		}

		expect(window.__xss_executed__).toBeUndefined();
		expect(window.__xss_frame__).toBeUndefined();
		expect(window.__xss_onerror__).toBeUndefined();
	});

	it("external links get noopener/noreferrer + target=_blank", () => {
		const { container } = render(
			<OperatorDocument>[ext](https://tum.de) · [int](/privacy)</OperatorDocument>,
		);
		const [ext, int] = [...container.querySelectorAll("a")];
		assert(ext);
		assert(int);
		expect(ext.getAttribute("target")).toBe("_blank");
		expect(ext.getAttribute("rel")).toBe("noopener noreferrer");
		expect(int.getAttribute("target")).toBeNull();
		expect(int.getAttribute("rel")).toBeNull();
	});

	it("gives a link inside the text the heading that it names, also below a section", () => {
		render(
			<OperatorNotice
				outline={documentOutline(
					"Read [who to ask](#who-to-ask).\n\n## Data\n\n### Who *to* ask\n\nThe team.\n",
				)}
			/>,
		);
		const fragment = screen.getByRole("link", { name: "who to ask" }).getAttribute("href");
		expect(fragment).toBe(`#${screen.getByRole("heading", { name: "Who to ask" }).id}`);
	});

	it("stacks a table with long cells and keeps the name of each column", () => {
		const long = "Until the last workspace stops monitoring the repository that holds the work.";
		render(
			<OperatorDocument>{`| Data | Kept for |\n| --- | --- |\n| Your *work* | ${long} |`}</OperatorDocument>,
		);
		expect(screen.queryByRole("table")).toBeNull();
		expect(screen.getByRole("listitem").textContent).toBe(`Your workKept for${long}`);
	});

	it("keeps a table of short cells", () => {
		render(
			<OperatorDocument>
				{"| Data | Kept for |\n| --- | --- |\n| Work | 30 days |"}
			</OperatorDocument>,
		);
		expect(screen.getAllByRole("columnheader").map((cell) => cell.textContent)).toStrictEqual([
			"Data",
			"Kept for",
		]);
	});
});

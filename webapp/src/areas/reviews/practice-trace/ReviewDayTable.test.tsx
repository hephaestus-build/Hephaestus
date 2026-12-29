import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";

import type { ItemRef } from "@/api/types.gen";
import { Table, TableBody, TableRow } from "@/components/ui/table";
import { outlineDocument, reviewItem, trackerIssue } from "./fixtures";

import { ReviewItemCell } from "./ReviewDayTable";

const PULL_REQUEST_TITLE = reviewItem.title ?? "";

/** The title, then the provider and the kind of work. */
function workCell(item: ItemRef): string | null {
	render(
		<Table>
			<TableBody>
				<TableRow>
					<ReviewItemCell item={item} linked={false} />
				</TableRow>
			</TableBody>
		</Table>,
	);
	return screen.getByRole("cell").textContent;
}

describe("ReviewItemCell", () => {
	it("names the kind with the number, and the title without repeating it", () => {
		expect(workCell({ ...trackerIssue, title: "Make checkout retries safe #204" })).toBe(
			"Make checkout retries safeGitHubIssue #204",
		);
	});

	it("tells a pull request from an issue", () => {
		expect(workCell(reviewItem)).toBe(`${PULL_REQUEST_TITLE}GitHubPull request #1423`);
	});

	it("names a document once and identifies the provider", () => {
		expect(workCell({ ...outlineDocument, title: outlineDocument.label })).toBe(
			"Runbook: restoring a workspace from backupOutlineDocument",
		);
	});

	it("shows no second line when the title says nothing the name does not", () => {
		expect(workCell({ ...trackerIssue, title: trackerIssue.label })).toBe("GitHubIssue #204");
	});
});

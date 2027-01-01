import { cleanup, render, screen, within } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import type { ProfileReviewDetail } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";
import { InLevelStack } from "@/stories/level-stack";
import { openProfileReviewDetail } from "@/stories/profile-reviews-story-mock-data";
import { ProfileReviewLevel } from "./ProfileReviewLevel";

afterEach(cleanup);

function reviewOf(
	provider: string,
	kind: string,
	label: string,
	url: string | null,
	title: string | null = "Architecture notes",
) {
	const detail = {
		...openProfileReviewDetail,
		checks: [],
		practiceOutcomes: { met: 0, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 },
		review: {
			...openProfileReviewDetail.review,
			item: {
				...openProfileReviewDetail.review.item,
				kind,
				reference: exampleReference({
					provider,
					kind,
					id: "1",
					nativeLabel: label,
					title: title ?? undefined,
					url: url ?? undefined,
				}),
			},
		},
	} satisfies ProfileReviewDetail;
	render(
		<InLevelStack
			entry={{ kind: "review", id: detail.review.id }}
			path={{ behind: [], onClose: vi.fn() }}
		>
			{(level) => (
				<ProfileReviewLevel
					{...level}
					state={{ status: "ready", detail }}
					groupOf={() => undefined}
					onOpenPractice={vi.fn()}
					filters={{}}
					onFiltersChange={vi.fn()}
				/>
			)}
		</InLevelStack>,
	);
	return screen.getByRole("heading", { level: 2 });
}

it.each([
	{ provider: "OUTLINE", kind: "outline.document" },
	{ provider: "SLACK", kind: "chat.message" },
])("keeps a $provider link when the work has no provider number", ({ provider, kind }) => {
	const heading = reviewOf(
		provider,
		kind,
		"Architecture notes",
		"https://example.com/architecture",
	);
	screen.getByRole("dialog", { name: /Architecture notes/u });
	expect(
		within(heading)
			.getByRole("link", { name: /Architecture notes/u })
			.getAttribute("href"),
	).toBe("https://example.com/architecture");
});

it("does not invent a link for work with no URL", () => {
	expect(
		within(reviewOf("OUTLINE", "outline.document", "Architecture notes", null)).queryByRole("link"),
	).toBeNull();
});

it("keeps the provider number as the link for numbered work", () => {
	const heading = reviewOf(
		"GITLAB",
		"github.pull_request",
		"!12",
		"https://example.com/merge_requests/12",
	);
	expect(within(heading).getByRole("link", { name: /!12/u }).getAttribute("href")).toBe(
		"https://example.com/merge_requests/12",
	);
});

it("names untitled numbered work without the link's new-tab instruction", () => {
	reviewOf("GITLAB", "gitlab.merge_request", "!12", "https://example.com/merge_requests/12", null);
	screen.getByRole("dialog", { name: /^!12.*GitLab$/u });
});

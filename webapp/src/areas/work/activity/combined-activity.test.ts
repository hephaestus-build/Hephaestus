import { assert, expect, it, vi } from "vitest";
import { atlasWeek } from "@/stories/atlas-activity";
import { combinedActivity } from "./combined-activity";

function ready() {
	return {
		status: "ready" as const,
		period: atlasWeek.period,
		workspaceSlug: "atlas",
		items: atlasWeek.items,
		hasMore: true,
		isLoadingMore: false,
		stale: false,
		onLoadMore: vi.fn(),
	};
}

it("does not display either list when a read is refused or a range is stale", () => {
	const refusal = {
		status: "error" as const,
		error: { status: 403 },
		pending: false,
		onRetry: vi.fn(),
	};
	const code = ready();
	const other = { ...ready(), items: [], sourceItems: atlasWeek.sourceItems };
	const denied = combinedActivity(code, refusal);
	assert(denied.status === "error");
	expect(denied.error).toBe(refusal.error);
	expect(denied).not.toHaveProperty("items");
	const lost = combinedActivity(refusal, other);
	assert(lost.status === "error");
	expect(lost).not.toHaveProperty("sourceItems");
	lost.onRetry();
	expect(refusal.onRetry).toHaveBeenCalledOnce();
	expect(combinedActivity({ ...code, stale: true }, other)).toStrictEqual({ status: "loading" });
	expect(combinedActivity(code, { status: "loading" })).toStrictEqual({ status: "loading" });
});

it("keeps each reader's cursor independent and retries only the page that failed", () => {
	const code = ready();
	const other = { ...ready(), items: [], sourceItems: atlasWeek.sourceItems };
	const mixed = combinedActivity(code, other);
	assert(mixed.status === "ready");
	expect(mixed.items).toBe(code.items);
	expect(mixed.sourceItems).toBe(other.sourceItems);
	mixed.onLoadMore();
	expect(code.onLoadMore).toHaveBeenCalledOnce();
	expect(other.onLoadMore).toHaveBeenCalledOnce();
	const retry = combinedActivity(code, { ...other, loadMoreError: "Offline" });
	assert(retry.status === "ready");
	expect(retry.loadMoreError).toBe("Offline");
	retry.onLoadMore();
	expect(code.onLoadMore).toHaveBeenCalledOnce();
	expect(other.onLoadMore).toHaveBeenCalledTimes(2);
	const last = combinedActivity({ ...code, hasMore: false }, other);
	assert(last.status === "ready");
	last.onLoadMore();
	expect(code.onLoadMore).toHaveBeenCalledOnce();
	expect(other.onLoadMore).toHaveBeenCalledTimes(3);
});

it("does not wait for a code account when only the other tools were requested", () => {
	const other = { ...ready(), items: [], sourceItems: atlasWeek.sourceItems };
	expect(combinedActivity(undefined, other)).toBe(other);
});

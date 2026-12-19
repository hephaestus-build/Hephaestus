import type { pageBridge } from "@/lib/page-tools/bridge";

type Agent = Awaited<ReturnType<typeof pageBridge>>["agent"];

/**
 * What a page-tools query finds on the page now. UI SDK also returns the fields that left the page,
 * marked `offPage` and without actions. Story files share one page, so those can be another story's.
 */
export async function queryOnPage(agent: Agent, input: Parameters<Agent["query"]>[0]) {
	const found = await agent.query(input);
	if ("error" in found) {
		throw new Error(`The page-tools query failed: ${found.error}`);
	}
	return found.filter((entry) => entry.offPage !== true);
}

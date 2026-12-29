import type { ItemRef, ProviderReference, WorkOption } from "@/api/types.gen";
import { ITEM_KIND } from "@/lib/item-kinds";
import { isAvailableReference } from "@/lib/item-reference";

export type ExampleOption = Pick<WorkOption, "provider" | "kind" | "name">;

/** Use the workspace site while work options load. The public example has neither. */
export function exampleChanges(
	options: readonly ExampleOption[],
	sites: readonly ProviderReference[],
) {
	const change = options.find(({ kind }) => kind === ITEM_KIND.pullRequest);
	const site = sites.find(isAvailableReference);
	const gitlab = (change?.provider ?? site?.origin.provider) === "GITLAB";
	const provider = gitlab ? "GITLAB" : "GITHUB";
	const origin = { sourceKey: "example-shop", provider, name: gitlab ? "GitLab" : "GitHub" };
	const place = {
		availability: "AVAILABLE",
		id: "example-repository",
		kind: ITEM_KIND.repository,
		origin,
		noun:
			options.find((option) => option.provider === provider && option.kind === ITEM_KIND.repository)
				?.name ??
			(gitlab ? { one: "project", many: "projects" } : { one: "repository", many: "repositories" }),
		path: "example/web-shop",
	} as const;
	const noun =
		change?.name ??
		(gitlab
			? { one: "merge request", many: "merge requests" }
			: { one: "pull request", many: "pull requests" });
	function item(number: number, title: string) {
		const id = `example-${number}`;
		return {
			id,
			kind: ITEM_KIND.pullRequest,
			reference: {
				availability: "AVAILABLE",
				id,
				kind: ITEM_KIND.pullRequest,
				origin,
				place,
				noun,
				nativeLabel: `${gitlab ? "!" : "#"}${number}`,
				title,
			},
		} satisfies ItemRef;
	}
	return {
		coupon: item(28, "Fix the coupon check"),
		work: item(34, "Fix rounding of discounts in the cart total"),
		noun,
		place,
	};
}

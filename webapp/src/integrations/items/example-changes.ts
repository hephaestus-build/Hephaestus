import type { ItemRef, ProviderReference } from "@/api/types.gen";
import { setupByProvider } from "@/integrations/setup";
import { ITEM_KIND } from "@/lib/item-kinds";
import { isAvailableReference } from "@/lib/item-reference";
import type { WorkOption } from "@/lib/work-options";

export type ExampleOption = Pick<WorkOption, "provider" | "kind" | "name">;

const examples = [...setupByProvider.values()].flatMap(({ scm }) => (scm ? [scm] : []));

/** The public tutorial uses the first registered example. A workspace can supply its own nouns. */
export function exampleChanges(
	options: readonly ExampleOption[],
	sites: readonly ProviderReference[],
) {
	const sources = [
		...options
			.filter(({ kind }) => kind === ITEM_KIND.pullRequest || kind === ITEM_KIND.mergeRequest)
			.map(({ provider }) => provider),
		...sites.filter(isAvailableReference).map(({ origin }) => origin.provider),
	];
	const example =
		sources.map((provider) => setupByProvider.get(provider)?.scm).find(Boolean) ?? examples[0];
	if (!example) {
		throw new Error("The feedback tutorial needs a source control example.");
	}
	const { kind: provider, name } = example;
	const origin = { sourceKey: "example-shop", provider, name };
	const optionName = (kind: string) =>
		options.find((option) => option.provider === provider && option.kind === kind)?.name;
	const change = provider === "GITLAB" ? ITEM_KIND.mergeRequest : ITEM_KIND.pullRequest;
	const scope = provider === "GITLAB" ? ITEM_KIND.project : ITEM_KIND.repository;
	const place = {
		availability: "AVAILABLE",
		id: "example-repository",
		kind: scope,
		origin,
		noun: optionName(scope) ?? example.scope,
		path: "example/web-shop",
	} as const;
	const noun = optionName(change) ?? example.change;
	const { requestNumber } = example;
	function item(number: number, title: string) {
		const id = `example-${number}`;
		return {
			id,
			kind: change,
			reference: {
				availability: "AVAILABLE",
				id,
				kind: change,
				origin,
				place,
				noun,
				nativeLabel: requestNumber(number),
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

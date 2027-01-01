import type { ItemRef } from "@/api/types.gen";
import { setupByProvider } from "@/domain/integrations/setup";

/** The public example of feedback uses the first registered tool that has changes to review. */
export function exampleChanges() {
	const example = [...setupByProvider.values()].find(({ scm }) => scm)?.scm;
	if (!example) {
		throw new Error("The feedback tutorial needs a source control example.");
	}
	const { kind: provider, name } = example;
	const origin = { sourceKey: "example-shop", provider, name };
	const { changeKind: change, scopeKind: scope } = example;
	const place = {
		availability: "AVAILABLE",
		id: "example-repository",
		kind: scope,
		origin,
		noun: example.scope,
		path: "example/web-shop",
	} as const;
	const noun = example.change;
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

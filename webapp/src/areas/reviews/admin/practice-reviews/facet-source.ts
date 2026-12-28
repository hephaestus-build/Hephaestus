import type { FacetOption } from "@/components/patterns/results/FacetMultiSelect";

/** A failed refresh can still have options for the selected filters. */
export interface FacetSource<TOption = FacetOption> {
	options: TOption[];
	status: "pending" | "error" | "success";
}
